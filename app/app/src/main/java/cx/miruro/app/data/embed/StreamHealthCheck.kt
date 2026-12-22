package cx.miruro.app.data.embed

import cx.miruro.app.data.Http
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** The outcome of one ranged GET: health decision plus the small body prefix we already read. */
data class StreamProbe(
    val healthy: Boolean = false,
    val contentType: String? = null,
    val prefix: String = ""
)

/**
 * A cheap proof that a playlist is still served. A dead mirror answers 403 and an expired signature
 * does too; one small ranged GET tells either from a live playlist without pulling the video.
 */
class StreamHealthCheck {

    private val client =
        OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()

    suspend fun isHealthy(url: String, headers: Map<String, String> = emptyMap()): Boolean =
        probe(url, headers, rangeBytes = PREFIX_BYTES).healthy

    suspend fun probe(
        url: String,
        headers: Map<String, String> = emptyMap(),
        rangeBytes: Int = PROBE_BYTES
    ): StreamProbe = suspendCancellableCoroutine { continuation ->
        val call =
            try {
                client.newCall(request(url, headers, rangeBytes))
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(StreamProbe())
                return@suspendCancellableCoroutine
            }
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resume(StreamProbe())
                }

                override fun onResponse(call: Call, response: Response) {
                    val probe =
                        runCatching {
                            response.use { result ->
                                val prefix =
                                    result.body.byteStream().use { stream ->
                                        readBoundedText(stream, rangeBytes)
                                    }
                                val contentType = result.header("Content-Type")
                                StreamProbe(
                                    healthy =
                                        healthyResponse(
                                            code = result.code,
                                            contentType = contentType,
                                            prefix = prefix,
                                            hlsLike =
                                                isHlsLike(url) ||
                                                    isHlsLike(result.request.url.toString())
                                        ),
                                    contentType = contentType,
                                    prefix = prefix
                                )
                            }
                        }
                            .getOrDefault(StreamProbe())
                    if (continuation.isActive) continuation.resume(probe)
                }
            }
        )
    }

    /** Checks every candidate at once and keeps the healthy ones in the order they were given. */
    suspend fun healthy(streams: List<ResolvedEmbed>): List<ResolvedEmbed> = coroutineScope {
        streams
            .map { stream -> async { stream to isHealthy(stream.url, stream.headers) } }
            .awaitAll()
            .filter { it.second }
            .map { it.first }
    }

    internal fun request(
        url: String,
        headers: Map<String, String>,
        rangeBytes: Int = PREFIX_BYTES
    ): Request = Request.Builder()
        .url(url)
        .get()
        .header("Range", "bytes=0-${rangeBytes - 1}")
        .header("Accept", "*/*")
        .apply {
            if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                header("User-Agent", Http.UA)
            }
            headers.forEach { (name, value) -> header(name, value) }
        }
        .build()

    private companion object {
        const val TIMEOUT_SECONDS = 5L
        const val PREFIX_BYTES = HEALTH_PREFIX_BYTES
        const val PROBE_BYTES = METADATA_PROBE_BYTES
    }
}

internal const val HEALTH_PREFIX_BYTES = 2048
internal const val METADATA_PROBE_BYTES = 32 * 1024

/** Reads up to [cap] bytes, looping over fragmented responses rather than trusting one read. */
internal fun readBoundedText(stream: InputStream, cap: Int): String {
    if (cap <= 0) return ""
    val bytes = ByteArray(cap)
    var total = 0
    while (total < cap) {
        val read = stream.read(bytes, total, cap - total)
        if (read <= 0) break
        total += read
    }
    return if (total > 0) bytes.copyOf(total).decodeToString() else ""
}

/**
 * A URL that is not an .m3u8 but still looks like an HLS master needs the same playlist check:
 * a 200 HTML error page must not pass as healthy.
 */
internal fun isHlsLike(url: String): Boolean = url.contains(".m3u8", ignoreCase = true) ||
    (url.contains("master", ignoreCase = true) && url.contains("hls", ignoreCase = true))

/**
 * 2xx is enough for a progressive file. HLS must actually be a playlist, because a CDN error page
 * is often a 200 too.
 */
internal fun healthyResponse(
    code: Int,
    contentType: String?,
    prefix: String,
    hlsLike: Boolean
): Boolean {
    if (code !in 200..299) return false
    val hls =
        hlsLike ||
            contentType?.contains("mpegurl", ignoreCase = true) == true ||
            contentType?.contains("m3u", ignoreCase = true) == true
    if (!hls) return true
    return prefix.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("#EXTM3U")
}
