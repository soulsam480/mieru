package cx.miruro.app.data.embed

import cx.miruro.app.data.Http
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Body and final response URL of a fetched playlist; the URL may differ after redirects. */
internal data class PlaylistDocument(val body: String, val finalUrl: String)

internal const val MAX_PLAYLIST_BODY_BYTES = 64 * 1024
private const val MAX_REDIRECTS = 10
private const val DEFAULT_TOTAL_TIMEOUT_MS = 10_000L

/**
 * Reads a captured WebView playlist body with its headers. Redirects are followed manually with
 * a total time budget so sensitive headers are dropped when the origin changes and slow redirect
 * chains stay bounded, and the final response URL is kept so relative variant URIs resolve against
 * where the playlist really lives.
 */
internal class PlaylistBodyFetcher(
    private val client: OkHttpClient = defaultClient(),
    private val totalTimeoutMs: Long = DEFAULT_TOTAL_TIMEOUT_MS
) {
    suspend fun fetch(playlist: ResolvedEmbed): PlaylistDocument? {
        val initialRequest =
            try {
                buildRequest(playlist)
            } catch (_: Exception) {
                return null
            }
        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(totalTimeoutMs) {
                fetchFollowingRedirects(initialRequest)
            }
        }
    }

    private suspend fun fetchFollowingRedirects(initialRequest: Request): PlaylistDocument? {
        val initialUrl = initialRequest.url
        val noRedirects =
            client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        var request = initialRequest

        repeat(MAX_REDIRECTS + 1) {
            val response = awaitResponse(noRedirects.newCall(request)) ?: return null
            val redirect: Request? =
                response.use { result ->
                    if (result.code in REDIRECT_CODES) {
                        val location = result.header("Location") ?: return@use null
                        val nextUrl = result.request.url.resolve(location) ?: return@use null
                        sanitizeCrossHostRedirect(
                            request.newBuilder().url(nextUrl).build(),
                            initialUrl
                        )
                    } else {
                        if (!result.isSuccessful) return null
                        val body =
                            result.body.byteStream().use { stream ->
                                readBoundedText(stream, MAX_PLAYLIST_BODY_BYTES)
                            }
                        return PlaylistDocument(
                            body = body,
                            finalUrl = result.request.url.toString()
                        )
                    }
                }
            if (redirect == null) return null
            request = redirect
        }
        return null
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

    private suspend fun awaitResponse(call: Call): Response? =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resume(null)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (continuation.isActive) {
                            continuation.resume(response)
                        } else {
                            response.close()
                        }
                    }
                }
            )
        }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()

        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}

/** Drops cookies and auth-like headers whenever a redirect changes the full normalized origin. */
internal fun sanitizeCrossHostRedirect(request: Request, initialUrl: HttpUrl): Request =
    if (normalizedOrigin(request.url) == normalizedOrigin(initialUrl)) {
        request
    } else {
        request.newBuilder()
            .removeHeader("Cookie")
            .removeHeader("Authorization")
            .removeHeader("Proxy-Authorization")
            .build()
    }

internal fun normalizedOrigin(url: HttpUrl): String {
    val port =
        when {
            url.port != -1 -> url.port
            url.scheme.equals("https", ignoreCase = true) -> 443
            else -> 80
        }
    return "${url.scheme.lowercase()}://${url.host.lowercase()}:$port"
}
