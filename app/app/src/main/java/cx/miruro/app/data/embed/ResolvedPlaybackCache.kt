package cx.miruro.app.data.embed

import cx.miruro.app.data.Subtitle
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A provider page that may hand back a playlist. The app resolves these one at a time, so the
 * first working mirror starts playback and the rest arrive as extra sources.
 */
@Serializable
data class MirrorSource(val label: String, val url: String)

/** A playlist that resolved, with the mirror that served it. */
@Serializable
data class SourceStream(
    val label: String,
    val stream: ResolvedEmbed,
    /** The embed page that produced this source; blank for entries written before ranking. */
    val origin: String = ""
)

/**
 * Resolved playlists keyed by what was played. Mirrors sign their URLs and they expire, so entries
 * are dropped after [TTL_MS] and the mirror is asked again.
 *
 * The direct resolver writes from IO, so every access is synchronized. The file is optional: the
 * app attaches one in Application.onCreate, and tests can keep the cache in memory.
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
            return null
        }
        hit
    }

    fun put(key: Key, hit: Hit, now: Long = System.currentTimeMillis()) = synchronized(lock) {
        ensureLoaded(now)
        entries[key] = now to hit
        while (entries.size > MAX_ENTRIES) {
            val oldest = entries.entries.minByOrNull { it.value.first } ?: break
            entries.remove(oldest.key)
        }
        persist()
    }

    /** Records a playlist the player resolved in the background and retires its mirror. */
    fun addSource(key: Key, source: SourceStream, now: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            ensureLoaded(now)
            val (resolvedAt, hit) = entries[key] ?: return
            if (hit.sources.any { it.label == source.label }) return
            entries[key] =
                resolvedAt to
                hit.copy(
                    sources = hit.sources + source,
                    untried =
                        hit.untried.filterNot {
                            it.label == source.label ||
                                (source.origin.isNotBlank() && it.url == source.origin)
                        }
                )
            persist()
        }
    }

    /**
     * Moves the source the player refused to the end of its entry instead of dropping the whole
     * entry: a transient blip must not force a full re-resolve, and the source may work later.
     */
    fun demote(key: Key, label: String, now: Long = System.currentTimeMillis()): SourceStream? =
        synchronized(lock) {
            ensureLoaded(now)
            val (resolvedAt, hit) = entries[key] ?: return null
            val source = hit.sources.firstOrNull { it.label == label } ?: return null
            entries[key] =
                resolvedAt to
                hit.copy(sources = hit.sources.filterNot { it.label == label } + source)
            persist()
            source
        }

    /** Every source in an entry proved dead, so the whole entry is no better than a miss. */
    fun remove(key: Key): Unit = synchronized(lock) {
        ensureLoaded(System.currentTimeMillis())
        if (entries.remove(key) != null) persist()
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
