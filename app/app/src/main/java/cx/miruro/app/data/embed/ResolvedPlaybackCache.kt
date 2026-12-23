package cx.miruro.app.data.embed

import cx.miruro.app.data.Subtitle
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A provider page that may hand back a playlist. The app resolves these one at a time, so the
 * first working mirror starts playback and the rest arrive as extra sources.
 */
@Serializable
data class MirrorSource(val label: String, val url: String, val id: String = "")

/** A playlist that resolved, with the mirror that served it. */
@Serializable
data class SourceStream(
    val label: String,
    val stream: ResolvedEmbed,
    /** The embed page that produced this source; blank for entries written before ranking. */
    val origin: String = ""
) {
    /** Stable identity across label duplicates; cache and player dedupe on this. */
    val sourceId: String get() = stream.sourceId
}

/**
 * Resolved playlists keyed by what was played. Mirrors sign their URLs and they expire, so entries
 * are dropped after [TTL_MS] and the mirror is asked again.
 *
 * Every access is synchronized because this is one process-wide object shared by the detail screen
 * and the player, while the player also observes [revision] for late subtitles. The lock protects
 * the map and the file, not a caller's dispatcher. The file is optional: the app attaches one in
 * Application.onCreate, and tests can keep the cache in memory.
 */
object ResolvedPlaybackCache {
    @Serializable
    data class Key(val mediaId: String, val kind: String, val season: Int, val episode: Int)

    @Serializable
    data class Hit(
        val sources: List<SourceStream>,
        val caption: String,
        /** Mirrors that did not get a turn yet. */
        val untried: List<MirrorSource>,
        val subtitles: List<Subtitle> = emptyList()
    )

    @Serializable
    private data class StoredEntry(val resolvedAt: Long, val key: Key, val hit: Hit)

    @Serializable
    private data class StoredCache(val entries: List<StoredEntry> = emptyList())

    private const val TTL_MS = 20 * 60 * 1000L
    private const val MAX_ENTRIES = 100

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()
    private val entries = HashMap<Key, Pair<Long, Hit>>()
    private var file: File? = null
    private var loaded = false

    /** Bumped whenever an entry changes, so the player can pick up subtitles that arrive late. */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    fun attach(file: File) = synchronized(lock) {
        this.file = file
        entries.clear()
        loaded = false
        ensureLoaded(System.currentTimeMillis())
    }

    fun get(key: Key, now: Long = System.currentTimeMillis()): Hit? = synchronized(lock) {
        ensureLoaded(now)
        val (resolvedAt, hit) = entries[key] ?: return null
        if (now - resolvedAt > TTL_MS) {
            entries.remove(key)
            persist()
            _revision.update { it + 1 }
            return null
        }
        hit
    }

    fun put(key: Key, hit: Hit, now: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            ensureLoaded(now)
            entries[key] = now to hit.copy(sources = dedupeSources(hit.sources))
            while (entries.size > MAX_ENTRIES) {
                val oldest = entries.entries.minByOrNull { it.value.first } ?: break
                entries.remove(oldest.key)
            }
            persist()
            _revision.update { it + 1 }
        }
    }

    /** Records a playlist the player resolved in the background and retires its mirror. */
    fun addSource(key: Key, source: SourceStream, now: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            ensureLoaded(now)
            val (resolvedAt, hit) = entries[key] ?: return
            if (hit.sources.any { it.stream.sourceId == source.stream.sourceId }) return
            entries[key] =
                resolvedAt to
                hit.copy(
                    sources = hit.sources + source,
                    untried = retireUntried(hit.untried, source)
                )
            persist()
            _revision.update { it + 1 }
        }
    }

    /** Removes one mirror from the untried list once it resolved, failed, or was already cached. */
    fun settleOrigin(key: Key, origin: String, now: Long = System.currentTimeMillis()) {
        if (origin.isBlank()) return
        synchronized(lock) {
            ensureLoaded(now)
            val (resolvedAt, hit) = entries[key] ?: return
            val untried = hit.untried.filterNot { it.url == origin }
            if (untried.size == hit.untried.size) return
            entries[key] = resolvedAt to hit.copy(untried = untried)
            persist()
            _revision.update { it + 1 }
        }
    }

    /**
     * Subtitles arrive after playback has already started. Updating the entry lets the player pick
     * them up through [revision] without touching the source list.
     */
    fun addSubtitles(key: Key, subtitles: List<Subtitle>, now: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            ensureLoaded(now)
            val (resolvedAt, hit) = entries[key] ?: return
            if (hit.subtitles == subtitles) return
            entries[key] = resolvedAt to hit.copy(subtitles = subtitles)
            persist()
            _revision.update { it + 1 }
        }
    }

    /**
     * Moves the source the player refused to the end of its entry instead of dropping the whole
     * entry: a transient blip must not force a full re-resolve, and the source may work later.
     */
    fun demote(key: Key, label: String, now: Long = System.currentTimeMillis()): SourceStream? =
        moveToEnd(key, now) { it.label == label }

    /** Identity-based demote for sources whose readable labels can repeat across servers. */
    fun demoteSource(
        key: Key,
        sourceId: String,
        now: Long = System.currentTimeMillis()
    ): SourceStream? = moveToEnd(key, now) { it.stream.sourceId == sourceId }

    private fun moveToEnd(key: Key, now: Long, match: (SourceStream) -> Boolean): SourceStream? =
        synchronized(lock) {
            ensureLoaded(now)
            val (resolvedAt, hit) = entries[key] ?: return null
            val source = hit.sources.firstOrNull(match) ?: return null
            entries[key] =
                resolvedAt to
                hit.copy(sources = hit.sources.filterNot(match) + source)
            persist()
            _revision.update { it + 1 }
            source
        }

    /** Every source in an entry proved dead, so the whole entry is no better than a miss. */
    fun remove(key: Key): Unit = synchronized(lock) {
        ensureLoaded(System.currentTimeMillis())
        if (entries.remove(key) != null) {
            persist()
            _revision.update { it + 1 }
        }
    }

    private fun retireUntried(
        untried: List<MirrorSource>,
        source: SourceStream
    ): List<MirrorSource> = untried.filterNot { mirror ->
        mirror.label == source.label ||
            (source.origin.isNotBlank() && mirror.url == source.origin)
    }

    private fun dedupeSources(sources: List<SourceStream>): List<SourceStream> {
        val seen = HashSet<String>()
        return sources.filter { source -> seen.add(source.stream.sourceId) }
    }

    private fun ensureLoaded(now: Long) {
        if (loaded) return
        loaded = true
        val target = file ?: return
        val stored =
            if (target.exists()) {
                runCatching { json.decodeFromString<StoredCache>(target.readText()) }
                    .getOrDefault(StoredCache())
            } else {
                StoredCache()
            }
        val cutoff = now - TTL_MS
        stored.entries
            .filter { it.resolvedAt > cutoff }
            .sortedByDescending { it.resolvedAt }
            .take(MAX_ENTRIES)
            .forEach { entries[it.key] = it.resolvedAt to it.hit }
    }

    private fun persist() {
        val target = file ?: return
        runCatching {
            val kept = entries.entries.sortedByDescending { it.value.first }
            val data =
                StoredCache(
                    entries = kept.map {
                        StoredEntry(it.value.first, it.key, it.value.second)
                    }
                )
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeText(json.encodeToString(StoredCache.serializer(), data))
            if (!tmp.renameTo(target)) {
                target.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}
