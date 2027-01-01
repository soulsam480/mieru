package cx.miruro.app.data

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/** Result of flushing progress to disk. */
sealed interface PersistResult {
    data object Success : PersistResult

    data class Failure(val message: String) : PersistResult
}

/** Handle for one in-memory progress change; [await] waits for the write covering it. */
class ProgressWrite internal constructor(
    private val store: ProgressStore,
    internal val version: Long
) {
    suspend fun await(): PersistResult = store.awaitVersion(version)
}

/**
 * Watch-time tracking. Purely local: the web client keeps the same thing in localStorage
 * (`miruro:watching`), there is no server API for it.
 *
 * Updates commit to memory atomically and immediately. A store-owned single writer encodes the
 * latest snapshot and writes one small JSON file off the calling thread, so playback callbacks
 * never block on disk while a cancelled ViewModel cannot drop a submitted save. [awaitPersistence]
 * waits for disk and [persistError] surfaces a failed flush instead of claiming success.
 */
class ProgressStore(file: File) {
    private val file = file
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    private val lock = Any()
    private val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var loaded = false
    private var data = ProgressData()
    private var lastUpdatedAt = 0L
    private var version = 0L
    private var persistedVersion = 0L
    private var publishedVersion = 0L
    private var lastAttemptedVersion = 0L
    private var writeJob: Job? = null
    private val waiters = mutableListOf<Pair<Long, CompletableDeferred<PersistResult>>>()

    /** Last write failure, cleared once a later write succeeds. */
    private val _persistError = MutableStateFlow<String?>(null)
    val persistError: StateFlow<String?> = _persistError.asStateFlow()

    /** Bumped after a disk write commits so a screen showing "Continue watching" can refresh. */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private fun ensureLoadedLocked() {
        if (loaded) return
        data =
            if (file.exists()) {
                runCatching { json.decodeFromString<ProgressData>(file.readText()) }
                    .getOrDefault(ProgressData())
            } else {
                ProgressData()
            }
        // Recents used to be keyed by media id alone. Re-key once so an upgrading install does
        // not keep a stale card next to every show it starts watching again.
        data =
            data.copy(
                recents = data.recents.mapKeys { (_, item) -> "${item.kind}:${item.animeId}" }
            )
        data =
            data.copy(
                episodes = migrateLegacyEpisodesLocked(data.episodes, data.recents.values)
            )
        lastUpdatedAt =
            maxOf(
                data.recents.values.maxOfOrNull { it.updatedAt } ?: 0L,
                data.episodes.values.maxOfOrNull { it.updatedAt } ?: 0L
            )
        loaded = true
    }

    fun snapshot(): ProgressData = synchronized(lock) {
        ensureLoadedLocked()
        data
    }

    fun positionOf(kind: String, mediaId: String, season: Int, episode: Int): Long =
        progressOf(kind, mediaId, season, episode)?.positionMs ?: 0L

    fun positionOf(animeId: String, episode: Int): Long = positionOf(ANIME, animeId, 0, episode)

    fun positionOf(mediaId: String, season: Int, episode: Int): Long =
        progressOf(mediaId, season, episode)?.positionMs ?: 0L

    fun progressOf(kind: String, mediaId: String, season: Int, episode: Int): EpisodeProgress? =
        progressFor(kind, mediaId, season, episode)

    fun progressOf(animeId: String, episode: Int): EpisodeProgress? =
        progressFor(ANIME, animeId, 0, episode)

    fun progressOf(mediaId: String, season: Int, episode: Int): EpisodeProgress? =
        progressFor(null, mediaId, season, episode)

    /** Every section mixed, newest first: the library screen's "continue" list. */
    fun continueWatchingAll(limit: Int = 20): List<ContinueItem> =
        continueItems(kind = null, limit = limit)

    /** Newest first, skipping anything essentially finished. */
    fun continueWatching(kind: String = ANIME, limit: Int = 12): List<ContinueItem> =
        continueItems(kind = kind, limit = limit)

    /** Raw recent items for one section, newest first, including finished titles. */
    fun recentlyWatched(kind: String, limit: Int = 12): List<ContinueItem> {
        val current = snapshot()
        return current.recents.values
            .asSequence()
            .filter { it.kind == kind }
            .sortedByDescending { it.updatedAt }
            .take(limit)
            .toList()
    }

    private fun continueItems(kind: String?, limit: Int): List<ContinueItem> {
        val current = snapshot()
        val byOwner = indexEpisodes(current.episodes)
        return current.recents.values
            .asSequence()
            .filter { kind == null || it.kind == kind }
            .mapNotNull { recent ->
                continueItemFor(recent, byOwner[Owner(recent.kind, recent.animeId)].orEmpty())
            }
            .sortedByDescending { it.updatedAt }
            .take(limit)
            .toList()
    }

    /** One pass over the episode map; callers then look candidates up by exact owner. */
    private fun indexEpisodes(
        episodes: Map<String, EpisodeProgress>
    ): Map<Owner, List<OwnedEpisode>> {
        val index = HashMap<Owner, MutableList<OwnedEpisode>>()
        for ((key, progress) in episodes) {
            val locator = parseKey(key) ?: continue
            val owner = Owner(locator.kind, locator.mediaId)
            index.getOrPut(owner) { mutableListOf() }
                .add(OwnedEpisode(locator.season, locator.episode, progress))
        }
        return index
    }

    /**
     * The card follows the show's latest unfinished episode. A finished pointer must not hide
     * another episode that is still in progress, and legacy recents without an episode entry
     * keep working by falling back to the pointer itself.
     */
    private fun continueItemFor(recent: ContinueItem, episodes: List<OwnedEpisode>): ContinueItem? {
        val chosen =
            episodes
                .asSequence()
                .filter { !it.progress.isFinished }
                .maxWithOrNull(
                    compareBy<OwnedEpisode> { it.progress.updatedAt }
                        .thenBy { it.season }
                        .thenBy { it.episode }
                )
        if (chosen != null) {
            return recent.copy(
                season = chosen.season,
                episode = chosen.episode,
                positionMs = chosen.progress.positionMs,
                durationMs = chosen.progress.durationMs,
                updatedAt = maxOf(recent.updatedAt, chosen.progress.updatedAt)
            )
        }
        return recent.takeUnless { it.isFinished }
    }

    /** Records playback progress; the returned handle can be awaited for the disk write. */
    fun record(
        animeId: String,
        title: String,
        cover: String?,
        episode: Int,
        positionMs: Long,
        durationMs: Long,
        season: Int = 0,
        kind: String = ANIME
    ): ProgressWrite {
        val writeVersion =
            synchronized(lock) {
                ensureLoadedLocked()
                val now = nextTimestampLocked()
                val saved = normalizeProgress(positionMs, durationMs)
                val episodes = data.episodes.toMutableMap()
                episodes[episodeKey(kind, animeId, season, episode)] =
                    EpisodeProgress(saved.positionMs, saved.durationMs, now)

                val recents = data.recents.toMutableMap()
                val entry = "$kind:$animeId"
                val existing = recents[entry]
                recents[entry] =
                    ContinueItem(
                        animeId = animeId,
                        title = title.ifBlank { existing?.title.orEmpty() },
                        cover = cover ?: existing?.cover,
                        episode = episode,
                        positionMs = saved.positionMs,
                        durationMs = saved.durationMs,
                        updatedAt = now,
                        season = season,
                        kind = kind
                    )

                data = ProgressData(episodes = episodes.toMap(), recents = trimRecents(recents))
                val next = ++version
                scheduleWriteLocked(force = false)
                next
            }
        return ProgressWrite(this, writeVersion)
    }

    /**
     * Moves the Continue Watching pointer to an episode as soon as it opens. The episode's saved
     * position and duration are preserved; a newly opened episode starts at zero progress.
     */
    fun markOpened(
        animeId: String,
        title: String,
        cover: String?,
        episode: Int,
        season: Int = 0,
        kind: String = ANIME
    ): ProgressWrite {
        val writeVersion =
            synchronized(lock) {
                ensureLoadedLocked()
                val now = nextTimestampLocked()
                val storageKey = episodeKey(kind, animeId, season, episode)
                val episodeProgress =
                    data.episodes[storageKey]?.copy(updatedAt = now)
                        ?: EpisodeProgress(updatedAt = now)
                val episodes = data.episodes.toMutableMap()
                episodes[storageKey] = episodeProgress

                val recents = data.recents.toMutableMap()
                val entry = "$kind:$animeId"
                val existing = recents[entry]
                recents[entry] =
                    ContinueItem(
                        animeId = animeId,
                        title = title.ifBlank { existing?.title.orEmpty() },
                        cover = cover ?: existing?.cover,
                        episode = episode,
                        positionMs = episodeProgress.positionMs,
                        durationMs = episodeProgress.durationMs,
                        updatedAt = now,
                        season = season,
                        kind = kind
                    )

                data = ProgressData(episodes = episodes.toMap(), recents = trimRecents(recents))
                val next = ++version
                scheduleWriteLocked(force = false)
                next
            }
        return ProgressWrite(this, writeVersion)
    }

    /** Waits until the latest in-memory state has been flushed to disk (or failed). */
    suspend fun awaitPersistence(): PersistResult {
        val targetVersion =
            synchronized(lock) {
                ensureLoadedLocked()
                version
            }
        return awaitVersion(targetVersion)
    }

    internal suspend fun awaitVersion(version: Long): PersistResult {
        val deferred = CompletableDeferred<PersistResult>()
        val immediate: PersistResult? =
            synchronized(lock) {
                if (persistedVersion >= version) {
                    PersistResult.Success
                } else {
                    waiters += version to deferred
                    scheduleWriteLocked(force = true)
                    null
                }
            }
        return immediate ?: deferred.await()
    }

    /** Retries the latest in-memory state after [persistError] reports a failed write. */
    fun retryPersist(): ProgressWrite {
        val targetVersion =
            synchronized(lock) {
                ensureLoadedLocked()
                scheduleWriteLocked(force = true)
                version
            }
        return ProgressWrite(this, targetVersion)
    }

    private fun scheduleWriteLocked(force: Boolean) {
        if (persistedVersion >= version) return
        if (writeJob?.isActive == true) return
        if (!force && version <= lastAttemptedVersion) return
        val job =
            writeScope.launch(start = CoroutineStart.LAZY) {
                runWriteLoop()
            }
        writeJob = job
        job.start()
    }

    private suspend fun runWriteLoop() {
        try {
            while (true) {
                val (snapshot, targetVersion) =
                    synchronized(lock) {
                        if (persistedVersion >= version) return
                        lastAttemptedVersion = version
                        data to version
                    }
                val result =
                    try {
                        val payload = json.encodeToString(ProgressData.serializer(), snapshot)
                        writePayload(payload)
                    } catch (error: Exception) {
                        val message = error.message ?: error.javaClass.simpleName
                        System.err.println("ProgressStore: failed to encode ${file.name}: $message")
                        PersistResult.Failure(message)
                    }
                val keepGoing =
                    synchronized(lock) {
                        if (result is PersistResult.Success) {
                            if (targetVersion > persistedVersion) {
                                persistedVersion = targetVersion
                                val delta =
                                    (persistedVersion - publishedVersion)
                                        .coerceAtMost(Int.MAX_VALUE.toLong())
                                        .toInt()
                                if (delta > 0) {
                                    publishedVersion = persistedVersion
                                    _revision.value += delta
                                }
                            }
                            _persistError.value = null
                            completeWaitersThroughLocked(persistedVersion)
                            persistedVersion < version
                        } else {
                            val failure = result as PersistResult.Failure
                            _persistError.value = failure.message
                            failWaitersThroughLocked(targetVersion, failure)
                            version > targetVersion
                        }
                    }
                if (!keepGoing) return
            }
        } finally {
            val retry =
                synchronized(lock) {
                    writeJob = null
                    persistedVersion < version &&
                        (version > lastAttemptedVersion || waiters.isNotEmpty())
                }
            if (retry) {
                synchronized(lock) {
                    scheduleWriteLocked(force = waiters.isNotEmpty())
                }
            }
        }
    }

    private fun completeWaitersThroughLocked(throughVersion: Long) {
        val iterator = waiters.iterator()
        while (iterator.hasNext()) {
            val (waiterVersion, deferred) = iterator.next()
            if (waiterVersion <= throughVersion) {
                deferred.complete(PersistResult.Success)
                iterator.remove()
            }
        }
    }

    private fun failWaitersThroughLocked(throughVersion: Long, failure: PersistResult.Failure) {
        val iterator = waiters.iterator()
        while (iterator.hasNext()) {
            val (waiterVersion, deferred) = iterator.next()
            if (waiterVersion <= throughVersion) {
                deferred.complete(failure)
                iterator.remove()
            }
        }
    }

    private fun writePayload(payload: String): PersistResult {
        val tmp = File(file.parentFile, file.name + ".tmp")
        return try {
            try {
                tmp.writeText(payload)
                if (!tmp.renameTo(file)) {
                    file.writeText(payload)
                    tmp.delete()
                }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
            PersistResult.Success
        } catch (error: Exception) {
            val message = error.message ?: error.javaClass.simpleName
            System.err.println("ProgressStore: failed to write ${file.name}: $message")
            PersistResult.Failure(message)
        }
    }

    private fun migrateLegacyEpisodesLocked(
        episodes: Map<String, EpisodeProgress>,
        recents: Collection<ContinueItem>
    ): Map<String, EpisodeProgress> {
        var changed = false
        val migrated = LinkedHashMap<String, EpisodeProgress>(episodes.size)
        for ((key, progress) in episodes) {
            val locator = parseKey(key)
            if (locator != null) {
                migrated[key] = progress
                continue
            }
            val owners = legacyOwners(key, recents)
            if (owners.size == 1) {
                val owner = owners.single()
                val canonical = episodeKey(owner.kind, owner.mediaId, owner.season, owner.episode)
                val existing = migrated[canonical]
                if (existing == null || progress.updatedAt > existing.updatedAt) {
                    migrated[canonical] = progress
                }
                changed = true
            } else {
                migrated[key] = progress
            }
        }
        return if (changed) migrated else episodes
    }

    private fun legacyOwners(key: String, recents: Collection<ContinueItem>): Set<EpisodeLocator> {
        val owners = linkedSetOf<EpisodeLocator>()
        for (recent in recents) {
            val prefix = "${recent.animeId}:"
            if (!key.startsWith(prefix)) continue
            val parts = key.removePrefix(prefix).split(':')
            when (parts.size) {
                1 -> {
                    val episode = parts[0].toIntOrNull() ?: continue
                    owners += EpisodeLocator(recent.kind, recent.animeId, 0, episode)
                }

                2 -> {
                    val season = parts[0].toIntOrNull() ?: continue
                    val episode = parts[1].toIntOrNull() ?: continue
                    if (season > 0 && recent.kind == TV) {
                        owners += EpisodeLocator(recent.kind, recent.animeId, season, episode)
                    }
                }
            }
        }
        return owners
    }

    private fun progressFor(
        kind: String?,
        mediaId: String,
        season: Int,
        episode: Int
    ): EpisodeProgress? {
        val current = snapshot()
        if (kind != null) {
            current.episodes[episodeKey(kind, mediaId, season, episode)]?.let { return it }
            if (kind != TV && season > 0) return null
            return current.episodes[legacyKey(mediaId, season, episode)]
        }
        var best: EpisodeProgress? = null
        var bestPriority = Int.MAX_VALUE
        for ((entryKey, progress) in current.episodes) {
            val locator = parseKey(entryKey) ?: continue
            if (locator.mediaId != mediaId ||
                locator.season != season ||
                locator.episode != episode
            ) {
                continue
            }
            val priority = ownerPriority(locator.kind, season)
            if (priority < bestPriority ||
                (
                    priority == bestPriority &&
                        progress.updatedAt > (best?.updatedAt ?: Long.MIN_VALUE)
                    )
            ) {
                best = progress
                bestPriority = priority
            }
        }
        return best ?: current.episodes[legacyKey(mediaId, season, episode)]
    }

    private fun trimRecents(recents: Map<String, ContinueItem>): Map<String, ContinueItem> =
        recents.entries
            .sortedByDescending { it.value.updatedAt }
            .take(MAX_RECENTS)
            .associate { it.key to it.value }

    private fun normalizeProgress(positionMs: Long, durationMs: Long): SavedPosition {
        val duration = durationMs.coerceAtLeast(0L)
        val position = positionMs.coerceAtLeast(0L)
        return SavedPosition(
            positionMs = if (duration > 0L) position.coerceAtMost(duration) else position,
            durationMs = duration
        )
    }

    private fun nextTimestampLocked(): Long {
        val wall = System.currentTimeMillis()
        val next = if (lastUpdatedAt == Long.MAX_VALUE) lastUpdatedAt else lastUpdatedAt + 1L
        lastUpdatedAt = maxOf(wall, next)
        return lastUpdatedAt
    }

    private fun episodeKey(kind: String, mediaId: String, season: Int, episode: Int): String =
        "$KEY_PREFIX${kind.length}:$kind:${mediaId.length}:$mediaId:$season:$episode"

    private fun parseKey(key: String): EpisodeLocator? {
        if (!key.startsWith(KEY_PREFIX)) return null
        var index = KEY_PREFIX.length

        fun readField(): String? {
            val colon = key.indexOf(':', index)
            if (colon <= index) return null
            val length = key.substring(index, colon).toIntOrNull() ?: return null
            index = colon + 1
            if (length < 0 || index + length > key.length) return null
            val value = key.substring(index, index + length)
            index += length
            if (index >= key.length || key[index] != ':') return null
            index++
            return value
        }

        val kind = readField() ?: return null
        val mediaId = readField() ?: return null
        val parts = key.substring(index).split(':')
        if (parts.size != 2) return null
        val season = parts[0].toIntOrNull() ?: return null
        val episode = parts[1].toIntOrNull() ?: return null
        return EpisodeLocator(kind, mediaId, season, episode)
    }

    /**
     * Anime keys predate seasons and are stored as "$id:$episode"; season keys as
     * "$id:$season:$episode". Legacy files are migrated into kind-aware keys on load, and the
     * old strings remain readable as a fallback.
     */
    private fun legacyKey(mediaId: String, season: Int, episode: Int): String =
        if (season > 0) "$mediaId:$season:$episode" else "$mediaId:$episode"

    private data class EpisodeLocator(
        val kind: String,
        val mediaId: String,
        val season: Int,
        val episode: Int
    )

    private data class Owner(val kind: String, val mediaId: String)

    private data class OwnedEpisode(
        val season: Int,
        val episode: Int,
        val progress: EpisodeProgress
    )

    private data class SavedPosition(val positionMs: Long, val durationMs: Long)

    private companion object {
        const val ANIME = "ANIME"
        const val TV = "TV"
        const val MOVIE = "MOVIE"
        const val KEY_PREFIX = "v2:"
        const val MAX_RECENTS = 100

        fun ownerPriority(kind: String, season: Int): Int = when {
            season > 0 && kind == TV -> 0
            kind == ANIME -> 1
            kind == MOVIE -> 2
            kind == TV -> 3
            else -> 4
        }
    }
}
