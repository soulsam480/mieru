package cx.miruro.app.data.embed

import android.util.Log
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
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** The outcome of one ranged GET: health decision plus the small body prefix we already read. */
data class StreamProbe(
    val healthy: Boolean = false,
    val contentType: String? = null,
    val prefix: String = ""
)

/** One bounded HTTP GET for stream validation, with the final URL after redirects. */
internal data class StreamHttpResponse(
    val code: Int,
    val contentType: String?,
    val bytes: ByteArray,
    val finalUrl: String
)

/** Injectable transport so HLS segment validation is testable without network. */
internal interface StreamHttpFetcher {
    suspend fun fetch(
        url: String,
        headers: Map<String, String>,
        rangeBytes: Int?,
        maxBytes: Int
    ): StreamHttpResponse?
}

/**
 * A cheap proof that a playlist is still served. A dead mirror answers 403 and an expired signature
 * does too; one small ranged GET tells either from a live playlist without pulling the video. HLS
 * playlists also get a bounded first-segment sanity check so image/JSON placeholder segments do not
 * advertise a playable source.
 */
class StreamHealthCheck internal constructor(
    private val probeFetcher: StreamHttpFetcher,
    segmentFetcher: StreamHttpFetcher
) {
    constructor() : this(
        OkHttpStreamFetcher(defaultClient(HEALTH_TIMEOUT_SECONDS, HEALTH_TIMEOUT_SECONDS)),
        OkHttpStreamFetcher(
            defaultClient(SEGMENT_CONNECT_SECONDS, SEGMENT_TIMEOUT_SECONDS)
        )
    )

    private val hlsSegmentValidator = HlsSegmentValidator(segmentFetcher)

    suspend fun isHealthy(url: String, headers: Map<String, String> = emptyMap()): Boolean =
        probe(url, headers, rangeBytes = PREFIX_BYTES).healthy

    suspend fun probe(
        url: String,
        headers: Map<String, String> = emptyMap(),
        rangeBytes: Int = PROBE_BYTES
    ): StreamProbe {
        val fetched =
            probeFetcher.fetch(url, headers, rangeBytes, rangeBytes) ?: return StreamProbe()
        val prefix = fetched.bytes.decodeToString()
        val finalUrl = fetched.finalUrl.ifBlank { url }
        val healthy =
            healthyResponse(
                code = fetched.code,
                contentType = fetched.contentType,
                prefix = prefix,
                hlsLike = isHlsLike(url) || isHlsLike(finalUrl),
                dashLike = isDashLike(url) || isDashLike(finalUrl)
            )
        if (!healthy) return StreamProbe(false, fetched.contentType, prefix)
        if (isHlsManifestBody(prefix)) {
            val check = hlsSegmentValidator.validate(prefix, finalUrl, headers)
            if (!check.accepted) {
                logRejection(url, check)
                return StreamProbe(false, fetched.contentType, prefix)
            }
        }
        return StreamProbe(true, fetched.contentType, prefix)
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
    ): Request = buildStreamRequest(url, headers, rangeBytes)

    private fun logRejection(url: String, check: HlsSegmentCheck) {
        val host = runCatching { url.toHttpUrl().host }.getOrNull() ?: "?"
        runCatching {
            Log.d(
                TAG,
                "hls rejected host=$host reason=${check.reason} " +
                    "status=${check.status ?: "-"} bytes=${check.bytes}"
            )
        }
    }

    private companion object {
        const val TAG = "StreamHealthCheck"
        const val HEALTH_TIMEOUT_SECONDS = 5L
        const val SEGMENT_CONNECT_SECONDS = 3L
        const val SEGMENT_TIMEOUT_SECONDS = 4L
        const val PREFIX_BYTES = HEALTH_PREFIX_BYTES
        const val PROBE_BYTES = METADATA_PROBE_BYTES

        fun defaultClient(connectSeconds: Long, callSeconds: Long): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(connectSeconds, TimeUnit.SECONDS)
                .readTimeout(callSeconds, TimeUnit.SECONDS)
                .callTimeout(callSeconds, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build()
    }
}

private class OkHttpStreamFetcher(private val client: OkHttpClient) : StreamHttpFetcher {
    override suspend fun fetch(
        url: String,
        headers: Map<String, String>,
        rangeBytes: Int?,
        maxBytes: Int
    ): StreamHttpResponse? = suspendCancellableCoroutine { continuation ->
        val call =
            try {
                client.newCall(buildStreamRequest(url, headers, rangeBytes))
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(null)
                return@suspendCancellableCoroutine
            }
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resume(null)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result =
                        runCatching {
                            response.use { fetched ->
                                val bytes =
                                    fetched.body.byteStream().use { stream ->
                                        readBoundedBytes(stream, maxBytes)
                                    }
                                StreamHttpResponse(
                                    code = fetched.code,
                                    contentType = fetched.header("Content-Type"),
                                    bytes = bytes,
                                    finalUrl = fetched.request.url.toString()
                                )
                            }
                        }
                            .getOrNull()
                    if (continuation.isActive) continuation.resume(result)
                }
            }
        )
    }
}

internal fun buildStreamRequest(
    url: String,
    headers: Map<String, String>,
    rangeBytes: Int?
): Request = Request.Builder()
    .url(url)
    .get()
    .header("Accept", "*/*")
    .apply {
        if (rangeBytes != null && rangeBytes > 0) {
            header("Range", "bytes=0-${rangeBytes - 1}")
        }
        if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            header("User-Agent", Http.UA)
        }
        headers.forEach { (name, value) -> header(name, value) }
    }
    .build()

internal const val HEALTH_PREFIX_BYTES = 2048
internal const val METADATA_PROBE_BYTES = 32 * 1024

/** Reads up to [cap] bytes as UTF-8 text. */
internal fun readBoundedText(stream: InputStream, cap: Int): String =
    readBoundedBytes(stream, cap).decodeToString()

/**
 * A URL that is not an .m3u8 but still looks like an HLS master needs the same playlist check:
 * a 200 HTML error page must not pass as healthy.
 */
internal fun isHlsLike(url: String): Boolean = url.contains(".m3u8", ignoreCase = true) ||
    (url.contains("master", ignoreCase = true) && url.contains("hls", ignoreCase = true))

/** True for a DASH manifest URL, ignoring any query string or fragment. */
internal fun isDashLike(url: String): Boolean =
    url.trim().substringBefore('?').substringBefore('#').endsWith(".mpd", ignoreCase = true)

/** A DASH MPD document starts with `<MPD` after optional XML prolog/comments and whitespace. */
internal fun isDashManifestBody(body: String): Boolean {
    var text = body.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
    while (true) {
        text = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (text.startsWith("<?xml", ignoreCase = true)) {
            val end = text.indexOf("?>")
            if (end < 0) return false
            text = text.substring(end + 2)
            continue
        }
        if (text.startsWith("<!--")) {
            val end = text.indexOf("-->")
            if (end < 0) return false
            text = text.substring(end + 3)
            continue
        }
        break
    }
    return text.startsWith("<MPD", ignoreCase = true)
}

internal fun isHlsManifestBody(body: String): Boolean =
    body.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("#EXTM3U", ignoreCase = true)

/**
 * 2xx is enough for a progressive file. HLS and DASH must actually be their manifest, because a
 * CDN error page is often a 200 too.
 */
internal fun healthyResponse(
    code: Int,
    contentType: String?,
    prefix: String,
    hlsLike: Boolean,
    dashLike: Boolean = false
): Boolean {
    if (code !in 200..299) return false
    val type = contentType?.lowercase().orEmpty()
    val hls = hlsLike || type.contains("mpegurl") || type.contains("m3u")
    val dash = dashLike || type.contains("dash+xml") || type.contains("mpd")
    if (!hls && !dash) return true
    val validHls = hls && isHlsManifestBody(prefix)
    val validDash = dash && isDashManifestBody(prefix)
    return validHls || validDash
}
