package cx.miruro.app.data.embed

import cx.miruro.app.data.Http
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** An HTTP response for provider APIs that need the status code as well as the body. */
internal data class ProviderResponse(val status: Int, val body: String)

/**
 * Small GET helper shared by the direct HTTP providers. Non-2xx responses still return their body
 * so a caller can distinguish a 401 seed expiry from an ordinary miss. Network failures return
 * null, and cancellation cancels the underlying call.
 */
internal suspend fun fetchProvider(
    client: OkHttpClient,
    url: HttpUrl,
    headers: Map<String, String> = emptyMap()
): ProviderResponse? = suspendCancellableCoroutine { continuation ->
    val call =
        try {
            val request =
                Request.Builder()
                    .url(url)
                    .get()
                    .header("User-Agent", Http.UA)
                    .header("Accept", "*/*")
                    .apply { headers.forEach { (name, value) -> header(name, value) } }
                    .build()
            client.newCall(request)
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
                            ProviderResponse(fetched.code, fetched.body.string())
                        }
                    }
                        .getOrNull()
                if (continuation.isActive) continuation.resume(result)
            }
        }
    )
}
