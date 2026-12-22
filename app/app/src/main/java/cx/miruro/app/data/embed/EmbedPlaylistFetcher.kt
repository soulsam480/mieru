package cx.miruro.app.data.embed

import cx.miruro.app.data.Http
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Body and final response URL of a fetched playlist; the URL may differ after redirects. */
internal data class PlaylistDocument(val body: String, val finalUrl: String)

internal const val MAX_PLAYLIST_BODY_BYTES = 64 * 1024

/**
 * Reads a captured WebView playlist body with its headers. Redirects are followed, and the final
 * response URL is kept so relative variant URIs resolve against where the playlist really lives.
 */
internal class PlaylistBodyFetcher(private val client: OkHttpClient = defaultClient()) {
    suspend fun fetch(playlist: ResolvedEmbed): PlaylistDocument? =
        suspendCancellableCoroutine { continuation ->
            val request =
                try {
                    buildRequest(playlist)
                } catch (_: Exception) {
                    if (continuation.isActive) continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resume(null)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val document =
                            runCatching {
                                response.use { result ->
                                    if (!result.isSuccessful) {
                                        null
                                    } else {
                                        val body =
                                            result.body.byteStream().use { stream ->
                                                readBoundedText(stream, MAX_PLAYLIST_BODY_BYTES)
                                            }
                                        PlaylistDocument(
                                            body = body,
                                            finalUrl = result.request.url.toString()
                                        )
                                    }
                                }
                            }
                                .getOrNull()
                        if (continuation.isActive) continuation.resume(document)
                    }
                }
            )
        }

    internal fun buildRequest(playlist: ResolvedEmbed): Request = Request.Builder()
        .url(playlist.url)
        .get()
        .header("Accept", "*/*")
        .apply {
            if (playlist.headers.keys.none { it.equals("User-Agent", true) }) {
                header("User-Agent", Http.UA)
            }
            playlist.headers.forEach { (name, value) -> header(name, value) }
        }
        .build()

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }
}
