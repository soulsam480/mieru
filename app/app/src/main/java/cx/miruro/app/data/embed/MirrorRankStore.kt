package cx.miruro.app.data.embed

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Per-host health of the embed mirrors. The mirror that just resolved is tried first next time,
 * and one that just failed goes last, so a dead host cannot lead every resolve.
 */
object MirrorRankStore {

    @Serializable
    private data class HostRank(
        val successes: Int = 0,
        val failures: Int = 0,
        val lastSuccessAt: Long = 0L,
        val lastFailureAt: Long = 0L
    )

    @Serializable
    private data class StoredRanks(val hosts: Map<String, HostRank> = emptyMap())

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()
    private val hosts = LinkedHashMap<String, HostRank>()
    private var file: File? = null
    private var loaded = false

    fun attach(file: File) = synchronized(lock) {
        this.file = file
        hosts.clear()
        loaded = false
        ensureLoaded()
    }

    fun markSuccess(url: String, now: Long = System.currentTimeMillis()) = record(url, true, now)

    fun markFailure(url: String, now: Long = System.currentTimeMillis()) = record(url, false, now)

    /**
     * Lower sorts first: the most recent success, then hosts with no history, then the most recent
     * failure. One number keeps every call site a single sortedBy.
     */
    fun sortKey(url: String): Long = synchronized(lock) {
        ensureLoaded()
        val rank = hosts[hostOf(url)] ?: return 0L
        when {
            rank.lastSuccessAt > 0L && rank.lastSuccessAt >= rank.lastFailureAt ->
                -rank.lastSuccessAt

            rank.lastFailureAt > 0L -> rank.lastFailureAt

            else -> 0L
        }
    }

    private fun record(url: String, success: Boolean, now: Long) {
        val host = hostOf(url).takeIf { it.isNotBlank() } ?: return
        synchronized(lock) {
            ensureLoaded()
            val previous = hosts[host] ?: HostRank()
            hosts[host] =
                if (success) {
                    previous.copy(successes = previous.successes + 1, lastSuccessAt = now)
                } else {
                    previous.copy(failures = previous.failures + 1, lastFailureAt = now)
                }
            while (hosts.size > MAX_HOSTS) {
                val oldest =
                    hosts.entries.minByOrNull {
                        maxOf(it.value.lastSuccessAt, it.value.lastFailureAt)
                    } ?: break
                hosts.remove(oldest.key)
            }
            persist()
        }
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val target = file ?: return
        val stored =
            if (target.exists()) {
                runCatching { json.decodeFromString<StoredRanks>(target.readText()) }
                    .getOrDefault(StoredRanks())
            } else {
                StoredRanks()
            }
        hosts.putAll(stored.hosts)
    }

    private fun persist() {
        val target = file ?: return
        runCatching {
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeText(json.encodeToString(StoredRanks.serializer(), StoredRanks(hosts)))
            if (!tmp.renameTo(target)) {
                target.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    private fun hostOf(url: String): String =
        runCatching { url.toHttpUrl().host.removePrefix("www.") }
            .getOrNull()
            ?: url.substringAfter(
                "//"
            ).substringBefore('/').substringBefore(':').removePrefix("www.")

    private const val MAX_HOSTS = 100
}
