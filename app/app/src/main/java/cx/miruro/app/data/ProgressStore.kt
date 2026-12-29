package cx.miruro.app.data

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * Watch-time tracking. Purely local: the web client keeps the same thing in localStorage
 * (`miruro:watching`), there is no server API for it.
 *
 * One small JSON file, cached in memory, written atomically and never more than every few
 * seconds (the player throttles its calls).
 */
class ProgressStore(file: File) {
    private val file = file
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    private val lock = Any()

    private var loaded = false
    private var data = ProgressData()
    private var lastUpdatedAt = 0L

    /** Bumped on every write so a screen showing "Continue watching" can refresh itself. */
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

    fun positionOf(animeId: String, episode: Int): Long =
        snapshot().episodes[key(animeId, 0, episode)]?.positionMs ?: 0L

    fun positionOf(mediaId: String, season: Int, episode: Int): Long =
        snapshot().episodes[key(mediaId, season, episode)]?.positionMs ?: 0L

    fun progressOf(animeId: String, episode: Int): EpisodeProgress? =
        snapshot().episodes[key(animeId, 0, episode)]

    fun progressOf(mediaId: String, season: Int, episode: Int): EpisodeProgress? =
        snapshot().episodes[key(mediaId, season, episode)]

    /** Every section mixed, newest first: the library screen's "continue" list. */
    fun continueWatchingAll(limit: Int = 20): List<ContinueItem> =
        continueItems(kind = null, limit = limit)

    /** Newest first, skipping anything essentially finished. */
    fun continueWatching(kind: String = ANIME, limit: Int = 12): List<ContinueItem> =
        continueItems(kind = kind, limit = limit)

    private fun continueItems(kind: String?, limit: Int): List<ContinueItem> {
        val current = snapshot()
        return current.recents.values
            .asSequence()
            .filter { kind == null || it.kind == kind }
            .mapNotNull { recent -> continueItemFor(recent, current.episodes) }
            .sortedByDescending { it.updatedAt }
            .take(limit)
            .toList()
    }

    /**
     * The card follows the show's latest unfinished episode. A finished pointer must not hide
     * another episode that is still in progress, and legacy recents without an episode entry
     * keep working by falling back to the pointer itself.
     */
    private fun continueItemFor(
        recent: ContinueItem,
        episodes: Map<String, EpisodeProgress>
    ): ContinueItem? {
        val prefix = "${recent.animeId}:"
        val chosen =
            episodes.entries
                .asSequence()
                .filter { (key, _) -> key.startsWith(prefix) }
                .mapNotNull { (key, progress) ->
                    if (!progress.isUnfinished()) return@mapNotNull null
                    val (season, episode) =
                        parseEpisodeKey(key.removePrefix(prefix)) ?: return@mapNotNull null
                    EpisodeCandidate(season, episode, progress)
                }
                .maxWithOrNull(
                    compareBy<EpisodeCandidate> { it.progress.updatedAt }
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
        return recent.takeIf { it.isUnfinished() }
    }

    /** Records playback progress synchronously: a caller cancelled right after this keeps it. */
    fun record(
        animeId: String,
        title: String,
        cover: String?,
        episode: Int,
        positionMs: Long,
        durationMs: Long,
        season: Int = 0,
        kind: String = ANIME
    ) {
        synchronized(lock) {
            ensureLoadedLocked()
            val now = nextTimestampLocked()
            val saved = normalizeProgress(positionMs, durationMs)
            val episodes = data.episodes.toMutableMap()
            episodes[key(animeId, season, episode)] =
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

            data = ProgressData(episodes = episodes, recents = trimRecents(recents))
            persistLocked()
            _revision.value++
        }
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
    ) {
        synchronized(lock) {
            ensureLoadedLocked()
            val now = nextTimestampLocked()
            val episodeKey = key(animeId, season, episode)
            val episodeProgress =
                data.episodes[episodeKey]?.copy(updatedAt = now)
                    ?: EpisodeProgress(updatedAt = now)
            val episodes = data.episodes.toMutableMap()
            episodes[episodeKey] = episodeProgress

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

            data = ProgressData(episodes = episodes, recents = trimRecents(recents))
            persistLocked()
            _revision.value++
        }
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

    private fun parseEpisodeKey(suffix: String): Pair<Int, Int>? {
        val parts = suffix.split(':')
        return when (parts.size) {
            1 -> parts[0].toIntOrNull()?.let { 0 to it }

            2 -> {
                val season = parts[0].toIntOrNull() ?: return null
                val episode = parts[1].toIntOrNull() ?: return null
                season to episode
            }

            else -> null
        }
    }

    private fun persistLocked(): Boolean {
        val payload = json.encodeToString(ProgressData.serializer(), data)
        return try {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(payload)
            if (!tmp.renameTo(file)) {
                file.writeText(payload)
                tmp.delete()
            }
            true
        } catch (error: Exception) {
            System.err.println("ProgressStore: failed to write ${file.name}: ${error.message}")
            false
        }
    }

    private fun EpisodeProgress.isUnfinished(): Boolean =
        durationMs <= 0L || positionMs.toFloat() / durationMs < FINISHED_FRACTION

    private fun ContinueItem.isUnfinished(): Boolean =
        durationMs <= 0L || positionMs.toFloat() / durationMs < FINISHED_FRACTION

    /**
     * Anime keys predate seasons and are stored as "$id:$episode". Keeping that shape means an
     * existing install keeps its resume positions.
     */
    private fun key(mediaId: String, season: Int, episode: Int) =
        if (season > 0) "$mediaId:$season:$episode" else "$mediaId:$episode"

    private data class EpisodeCandidate(
        val season: Int,
        val episode: Int,
        val progress: EpisodeProgress
    )

    private data class SavedPosition(val positionMs: Long, val durationMs: Long)

    private companion object {
        const val ANIME = "ANIME"
        const val FINISHED_FRACTION = 0.95f
        const val MAX_RECENTS = 100
    }
}
