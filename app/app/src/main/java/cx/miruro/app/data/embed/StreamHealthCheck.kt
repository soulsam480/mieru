package cx.miruro.app.data.embed

import cx.miruro.app.data.Http
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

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
        withContext(Dispatchers.IO) {
            runCatching {
                val request =
                    Request.Builder()
                        .url(url)
                        .get()
                        .header("Range", "bytes=0-${PREFIX_BYTES - 1}")
                        .header("Accept", "*/*")
                        .apply {
                            if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                                header("User-Agent", Http.UA)
                            }
                            headers.forEach { (name, value) -> header(name, value) }
                        }
                        .build()

                client.newCall(request).execute().use { response ->
                    val prefix =
                        response.body.byteStream().use { stream ->
                            val bytes = ByteArray(PREFIX_BYTES)
                            val read = stream.read(bytes)
                            if (read > 0) bytes.copyOf(read).decodeToString() else ""
                        }
                    healthyResponse(
                        code = response.code,
                        contentType = response.header("Content-Type"),
                        prefix = prefix,
                        hlsUrl = url.contains(".m3u8", ignoreCase = true)
                    )
                }
            }.getOrDefault(false)
        }

    /** Checks every candidate at once and keeps the healthy ones in the order they were given. */
    suspend fun healthy(streams: List<ResolvedEmbed>): List<ResolvedEmbed> = coroutineScope {
        streams
            .map { stream -> async { stream to isHealthy(stream.url, stream.headers) } }
            .awaitAll()
            .filter { it.second }
            .map { it.first }
    }

    private companion object {
        const val TIMEOUT_SECONDS = 5L
        const val PREFIX_BYTES = 2048
    }
}

/**
 * 2xx is enough for a progressive file. HLS must actually be a playlist, because a CDN error page
 * is often a 200 too.
 */
internal fun healthyResponse(
    code: Int,
    contentType: String?,
    prefix: String,
    hlsUrl: Boolean
): Boolean {
    if (code !in 200..299) return false
    val hls =
        hlsUrl ||
            contentType?.contains("mpegurl", ignoreCase = true) == true ||
            contentType?.contains("m3u", ignoreCase = true) == true
    if (!hls) return true
    return prefix.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("#EXTM3U")
}
