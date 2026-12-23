package cx.miruro.app.data.embed

import cx.miruro.app.data.Http
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

internal const val VIDLINK_API_HOST = "vidlink.pro"
internal const val VIDLINK_API_PREFIX = "/api/b/"
internal const val VIDLINK_PLAYBACK_ENVIRONMENT_HEADER = "X-Playback-Environment"
internal const val VIDLINK_PLAYBACK_ENVIRONMENT = "dash-hevc"
internal const val MAX_VIDLINK_API_BODY_BYTES = 512 * 1024
internal const val VIDLINK_PROXY_TIMEOUT_MS = 7_000L

/** Only the vidlink playback API is proxied, and only on its exact host and path prefix. */
internal fun isVidlinkApiUrl(url: String): Boolean {
    val parsed = url.toHttpUrlOrNull() ?: return false
    return parsed.scheme == "https" &&
        parsed.host.equals(VIDLINK_API_HOST, ignoreCase = true) &&
        parsed.encodedPath.startsWith(VIDLINK_API_PREFIX)
}

private val VIDLINK_PROXY_HEADER_NAMES =
    setOf(
        "referer",
        "origin",
        "user-agent",
        "cookie",
        "authorization",
        "accept",
        "accept-language"
    )

/**
 * Builds the API request headers from the WebView's request, the cookie jar and the page URL.
 * Volatile browser headers are dropped so OkHttp can decode the response itself, and the
 * capability header is forced to `dash-hevc` so the provider returns its DASH manifest.
 */
internal fun vidlinkApiHeaders(
    apiUrl: String,
    requestHeaders: Map<String, String>,
    cookie: String?,
    fallbackReferer: String,
    fallbackUserAgent: String = Http.UA
): Map<String, String> {
    val parsed = apiUrl.toHttpUrlOrNull()
    val headers = LinkedHashMap<String, String>()
    val seen = HashSet<String>()
    var requestCookie: String? = null
    requestHeaders.forEach { (name, value) ->
        if (value.isBlank()) return@forEach
        val lower = name.lowercase()
        if (lower == "cookie") {
            requestCookie = value
            return@forEach
        }
        if (lower == VIDLINK_PLAYBACK_ENVIRONMENT_HEADER.lowercase()) return@forEach
        if ((lower in VIDLINK_PROXY_HEADER_NAMES || lower.startsWith("x-")) && seen.add(lower)) {
            headers[name] = value
        }
    }
    if (!seen.contains("user-agent") && fallbackUserAgent.isNotBlank()) {
        headers["User-Agent"] = fallbackUserAgent
        seen += "user-agent"
    }
    if (!seen.contains("origin") && parsed != null) {
        headers["Origin"] = originOf(parsed)
        seen += "origin"
    }
    if (!seen.contains("referer") && fallbackReferer.isNotBlank()) {
        headers["Referer"] = fallbackReferer
        seen += "referer"
    }
    val effectiveCookie = cookie?.takeIf { it.isNotBlank() } ?: requestCookie
    if (effectiveCookie != null) {
        headers["Cookie"] = effectiveCookie
    }
    headers[VIDLINK_PLAYBACK_ENVIRONMENT_HEADER] = VIDLINK_PLAYBACK_ENVIRONMENT
    return headers
}

private fun originOf(url: HttpUrl): String {
    val defaultPort = if (url.scheme == "https") 443 else 80
    val port = if (url.port == defaultPort) "" else ":${url.port}"
    return "${url.scheme}://${url.host}$port"
}

internal class VidlinkProxyBody(
    val statusCode: Int,
    val contentType: String?,
    val headers: Map<String, String>,
    val body: ByteArray
)

internal fun interface VidlinkApiFetcher {
    /** Returns the bounded API response, or null on timeout or transport failure. */
    fun get(url: String, headers: Map<String, String>, maxBytes: Int): VidlinkProxyBody?
}

internal data class VidlinkProxyAttempt(
    val body: VidlinkProxyBody?,
    val statusCode: Int?,
    val reason: String
)

/**
 * Validates one API response before handing it back to the WebView. Non-2xx, empty, oversized,
 * non-JSON or transport-failed responses return a null body so the original WebView request runs.
 */
internal fun validateVidlinkApiResponse(
    statusCode: Int,
    contentType: String?,
    headers: Map<String, String>,
    body: ByteArray,
    maxBytes: Int = MAX_VIDLINK_API_BODY_BYTES
): VidlinkProxyAttempt {
    if (statusCode !in 200..299) return VidlinkProxyAttempt(null, statusCode, "http-$statusCode")
    if (body.isEmpty()) return VidlinkProxyAttempt(null, statusCode, "empty")
    if (body.size > maxBytes) return VidlinkProxyAttempt(null, statusCode, "oversized")
    val text = body.decodeToString().trimStart('\uFEFF', ' ', '\n', '\r', '\t')
    if (!text.startsWith("{")) return VidlinkProxyAttempt(null, statusCode, "non-json")
    val parsed = runCatching { Json.parseToJsonElement(text) }.getOrNull()
    if (parsed !is JsonObject) return VidlinkProxyAttempt(null, statusCode, "non-json")
    return VidlinkProxyAttempt(
        body =
            VidlinkProxyBody(
                statusCode = statusCode,
                contentType = contentType,
                headers = filterVidlinkResponseHeaders(headers),
                body = body
            ),
        statusCode = statusCode,
        reason = "ok"
    )
}

private val DROPPED_RESPONSE_HEADERS =
    setOf(
        "content-encoding",
        "content-length",
        "transfer-encoding",
        "connection",
        "keep-alive",
        "proxy-authenticate",
        "proxy-authorization",
        "te",
        "trailer",
        "upgrade"
    )

internal fun filterVidlinkResponseHeaders(headers: Map<String, String>): Map<String, String> =
    headers.filterKeys { it.lowercase() !in DROPPED_RESPONSE_HEADERS }

/** Splits a response Content-Type into the MIME type and charset WebResourceResponse needs. */
internal fun proxyContentType(contentType: String?): Pair<String, String> {
    val raw = contentType?.trim().orEmpty()
    if (raw.isEmpty()) return "application/json" to "utf-8"
    val parts = raw.split(';')
    val mime = parts.firstOrNull()?.trim().orEmpty().ifBlank { "application/json" }
    val charset =
        parts
            .drop(1)
            .firstNotNullOfOrNull { part ->
                val trimmed = part.trim()
                if (trimmed.startsWith("charset=", ignoreCase = true)) {
                    trimmed.substringAfter('=').trim().trim('"').takeIf { it.isNotBlank() }
                } else {
                    null
                }
            }
            ?.lowercase() ?: "utf-8"
    return mime to charset
}

internal class VidlinkApiProxy(
    private val fetcher: VidlinkApiFetcher = OkHttpVidlinkApiFetcher(),
    private val maxBytes: Int = MAX_VIDLINK_API_BODY_BYTES
) {
    fun intercept(
        url: String,
        requestHeaders: Map<String, String>,
        cookie: String?,
        fallbackReferer: String,
        fallbackUserAgent: String = Http.UA
    ): VidlinkProxyAttempt {
        if (!isVidlinkApiUrl(url)) {
            return VidlinkProxyAttempt(null, null, "not-vidlink-api")
        }
        val headers =
            vidlinkApiHeaders(url, requestHeaders, cookie, fallbackReferer, fallbackUserAgent)
        val response =
            try {
                fetcher.get(url, headers, maxBytes)
            } catch (_: Exception) {
                null
            } ?: return VidlinkProxyAttempt(null, null, "fetch-failed")
        return validateVidlinkApiResponse(
            response.statusCode,
            response.contentType,
            response.headers,
            response.body,
            maxBytes
        )
    }
}

internal class OkHttpVidlinkApiFetcher(private val client: OkHttpClient = defaultClient()) :
    VidlinkApiFetcher {
    override fun get(url: String, headers: Map<String, String>, maxBytes: Int): VidlinkProxyBody? {
        val request =
            try {
                Request.Builder()
                    .url(url)
                    .get()
                    .apply { headers.forEach { (name, value) -> header(name, value) } }
                    .build()
            } catch (_: Exception) {
                return null
            }
        return try {
            client.newCall(request).execute().use { response ->
                val responseHeaders = LinkedHashMap<String, String>()
                for (index in 0 until response.headers.size) {
                    val name = response.headers.name(index)
                    val value = response.headers.value(index)
                    val existing = responseHeaders[name]
                    responseHeaders[name] =
                        if (existing == null) value else "$existing, $value"
                }
                val statusCode = response.code
                val contentType = response.header("Content-Type")
                val body =
                    if (statusCode in 200..299) {
                        response.body.byteStream().use { stream ->
                            readBoundedBytes(stream, maxBytes + 1)
                        }
                    } else {
                        ByteArray(0)
                    }
                VidlinkProxyBody(statusCode, contentType, responseHeaders, body)
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(VIDLINK_PROXY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(VIDLINK_PROXY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(VIDLINK_PROXY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }
}

/** Reads up to [cap] bytes so an oversized API response is detected without unbounded memory. */
internal fun readBoundedBytes(stream: InputStream, cap: Int): ByteArray {
    if (cap <= 0) return ByteArray(0)
    val out = ByteArrayOutputStream(minOf(cap, 8192))
    val buffer = ByteArray(4096)
    var remaining = cap
    while (remaining > 0) {
        val read = stream.read(buffer, 0, minOf(buffer.size, remaining))
        if (read <= 0) break
        out.write(buffer, 0, read)
        remaining -= read
    }
    return out.toByteArray()
}
