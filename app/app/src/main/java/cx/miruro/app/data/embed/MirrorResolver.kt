package cx.miruro.app.data.embed

import android.content.Context
import android.util.Log
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** The seam a detail screen uses to resolve one mirror; a fake can stand in for it in tests. */
interface MirrorSourceResolver {
    suspend fun sources(context: Context, embedUrl: String, label: String): List<ResolvedEmbed>

    /**
     * Resolves one mirror and calls [onSource] as soon as each healthy source is confirmed.
     * The default keeps simple fakes useful: it resolves everything, then emits the list.
     */
    suspend fun streamSources(
        context: Context,
        embedUrl: String,
        label: String,
        onSource: suspend (ResolvedEmbed) -> Unit
    ): List<ResolvedEmbed> {
        val streams = sources(context, embedUrl, label)
        streams.forEach { onSource(it) }
        return streams
    }

    suspend fun isHealthy(stream: ResolvedEmbed): Boolean
}

/**
 * Shared retry/fallback flow used by the production mirror resolver and its tests. A direct set
 * is inspected first; only when it yields no healthy source does Vidrock get one fresh retry and,
 * failing that, the WebView fallback. Healthy sources are emitted through [onSource] as soon as
 * [inspect] confirms them, while the returned list keeps every healthy source once.
 */
internal suspend fun streamMirrorSources(
    direct: Boolean,
    fetchDirect: suspend () -> List<ResolvedEmbed>,
    fetchWeb: suspend () -> List<ResolvedEmbed>,
    inspect: suspend (List<ResolvedEmbed>, suspend (ResolvedEmbed) -> Unit) -> List<ResolvedEmbed>,
    onSource: suspend (ResolvedEmbed) -> Unit = {},
    onRetry: (Int) -> Unit = {}
): List<ResolvedEmbed> {
    val healthy = Collections.synchronizedList(mutableListOf<ResolvedEmbed>())
    val seen = Collections.synchronizedSet(mutableSetOf<String>())
    val emit: suspend (ResolvedEmbed) -> Unit = { stream ->
        if (seen.add(stream.sourceId)) {
            healthy += stream
            onSource(stream)
        }
    }

    if (direct) {
        val first = fetchOrEmpty(fetchDirect)
        if (first.isNotEmpty()) {
            inspect(first, emit)
            if (healthy.isEmpty()) {
                onRetry(first.size)
                val retry = fetchOrEmpty(fetchDirect)
                if (retry.isNotEmpty()) inspect(retry, emit)
            }
        }
    }

    if (healthy.isEmpty()) {
        val web = fetchOrEmpty(fetchWeb)
        if (web.isNotEmpty()) inspect(web, emit)
    }
    return synchronized(healthy) { healthy.toList() }
}

private suspend fun fetchOrEmpty(fetch: suspend () -> List<ResolvedEmbed>): List<ResolvedEmbed> =
    try {
        fetch()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        emptyList()
    }

/** The player and health check both read [ResolvedEmbed.headers], so the Referer rides along. */
internal fun directEmbed(stream: VidrockStream, label: String): ResolvedEmbed = ResolvedEmbed(
    url = stream.url,
    headers =
        if (stream.referer.isBlank()) {
            emptyMap()
        } else {
            mapOf("Referer" to stream.referer)
        },
    provider = if (stream.server.isBlank()) label else "$label · ${stream.server}",
    server = stream.server,
    language = stream.language,
    flag = stream.flag
)

/**
 * One mirror in, healthy playlists out. Vidrock pages resolve over HTTP; every other mirror keeps
 * the hidden-WebView path. A direct failure falls back to the WebView for that URL, so a redeploy
 * that defeats key extraction does not remove the mirror. The outcome feeds the rank store.
 */
class MirrorResolver(
    private val web: EmbedResolver = EmbedResolver(),
    private val health: StreamHealthCheck = StreamHealthCheck(),
    inspector: SourceInspector? = null
) : MirrorSourceResolver {

    private val sourceInspector = inspector ?: SourceInspector(health)

    override suspend fun sources(
        context: Context,
        embedUrl: String,
        label: String
    ): List<ResolvedEmbed> = streamSources(context, embedUrl, label) {}

    override suspend fun streamSources(
        context: Context,
        embedUrl: String,
        label: String,
        onSource: suspend (ResolvedEmbed) -> Unit
    ): List<ResolvedEmbed> {
        val mirror = hostOf(embedUrl)
        val direct = VidrockResolver.supports(embedUrl)
        logD("mirror=$mirror choice=${if (direct) "direct" else "web"}")

        val healthy =
            streamMirrorSources(
                direct = direct,
                fetchDirect = { directSources(embedUrl, label) },
                fetchWeb = { webSources(context, embedUrl, label) },
                inspect = { candidates, emit -> inspectAll(mirror, candidates, emit) },
                onSource = onSource,
                onRetry = { count ->
                    logD("mirror=$mirror direct first-set health=0/$count, retrying once")
                }
            )
        if (healthy.isEmpty()) {
            logW("mirror=$mirror resolved nothing")
            MirrorRankStore.markFailure(embedUrl)
            return emptyList()
        }
        MirrorRankStore.markSuccess(embedUrl)
        return healthy
    }

    override suspend fun isHealthy(stream: ResolvedEmbed): Boolean =
        health.isHealthy(stream.url, stream.headers)

    private suspend fun directSources(embedUrl: String, label: String): List<ResolvedEmbed> = try {
        VidrockResolver.resolve(embedUrl).map { directEmbed(it, label) }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        logW("mirror=${hostOf(embedUrl)} direct failed", error)
        emptyList()
    }

    private suspend fun webSources(
        context: Context,
        embedUrl: String,
        label: String
    ): List<ResolvedEmbed> = try {
        web.resolveAll(context, embedUrl, label)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        logW("mirror=${hostOf(embedUrl)} web failed", error)
        emptyList()
    }

    private suspend fun inspectAll(
        mirror: String,
        candidates: List<ResolvedEmbed>,
        onHealthy: suspend (ResolvedEmbed) -> Unit
    ): List<ResolvedEmbed> = coroutineScope {
        if (candidates.isEmpty()) return@coroutineScope emptyList()
        val permits = Semaphore(MAX_INSPECT_CONCURRENCY)
        val emitted = Collections.synchronizedList(mutableListOf<ResolvedEmbed>())
        val jobs =
            candidates.map { candidate ->
                launch {
                    permits.withPermit {
                        try {
                            sourceInspector.inspect(candidate) { stream ->
                                emitted += stream
                                onHealthy(stream)
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Exception) {
                            logW("mirror=$mirror inspect failed", error)
                        }
                    }
                }
            }
        jobs.joinAll()
        val result = synchronized(emitted) { emitted.toList() }
        logD("mirror=$mirror health=${result.size}/${candidates.size}")
        result
    }

    private fun hostOf(url: String): String =
        url.substringAfter("//").substringBefore('/').ifBlank { url }

    /** Local unit tests have no Android logger; logging must never affect a resolve. */
    private fun logD(message: String) {
        runCatching { Log.d(TAG, message) }
    }

    private fun logW(message: String, error: Throwable? = null) {
        runCatching {
            if (error == null) Log.w(TAG, message) else Log.w(TAG, message, error)
        }
    }

    private companion object {
        const val TAG = "MirrorResolver"
        const val MAX_INSPECT_CONCURRENCY = 6
    }
}
