package cx.miruro.app.data.embed

import android.util.Log
import cx.miruro.app.data.Http
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** One decrypted playlist, named by the server that published it in the API response. */
internal data class VidrockStream(
    val server: String,
    val language: String,
    val type: String,
    val url: String,
    /** Origin of the final embed page, sent as the Referer for playback and health checks. */
    val referer: String,
    val flag: String = ""
)

/** One entry of vidrock's provider JSON, kept separate so parsing is testable off the network. */
@Serializable
internal data class VidrockProvider(
    val url: String = "",
    val language: String = "",
    val type: String = "",
    val flag: String = ""
)

internal fun parseVidrockProviders(body: String): Map<String, VidrockProvider>? =
    runCatching { vidrockJson.decodeFromString<Map<String, VidrockProvider>>(body) }.getOrNull()

internal fun decryptVidrockStreams(
    entries: Map<String, VidrockProvider>,
    key: ByteArray,
    referer: String
): List<VidrockStream> = entries.entries.filter {
    it.value.url.isNotBlank()
}.mapNotNull { (server, provider) ->
    runCatching { VidrockCrypto.decrypt(provider.url, key) }
        .getOrNull()
        ?.takeIf { it.startsWith("http") }
        ?.let {
            VidrockStream(
                server = server,
                language = provider.language,
                type = provider.type,
                url = it,
                referer = referer,
                flag = provider.flag
            )
        }
}

private val vidrockJson = Json { ignoreUnknownKeys = true }

/**
 * Reads vidrock's provider JSON directly. The JSON holds AES-GCM encrypted playlist URLs; the key
 * sits in the site bundle and changes when the site deploys, so it is extracted once per run and
 * re-extracted when a decrypt fails. The final page origin rides on every stream as its Referer,
 * because some CDNs gate on it. No WebView or cookies are involved.
 */
internal object VidrockResolver {

    private val client =
        OkHttpClient.Builder()
            .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

    @Volatile private var cached: CachedKey? = null

    fun supports(embedUrl: String): Boolean {
        val host = hostOf(embedUrl) ?: return false
        return host == "vidrock.to" || host == "vidrock.net"
    }

    /** The API path the embed URL maps to, or null when it is not a vidrock page shape. */
    fun apiPath(embedUrl: String): String? {
        val segments = runCatching { embedUrl.toHttpUrl().pathSegments }
            .getOrNull()
            ?.filter { it.isNotBlank() }
            ?: return null
        return when {
            segments.size >= 4 && segments[0] == "tv" ->
                "/api/tv/${segments[1]}/${segments[2]}/${segments[3]}"

            segments.size >= 2 && segments[0] == "movie" -> "/api/movie/${segments[1]}"

            else -> null
        }
    }

    suspend fun resolve(embedUrl: String): List<VidrockStream> = withContext(Dispatchers.IO) {
        val apiUrl = apiUrlFor(embedUrl)
        if (apiUrl == null) {
            log("route missing host=${hostOf(embedUrl)}")
            return@withContext emptyList()
        }
        val payload = fetchProviders(apiUrl)
        if (payload == null) {
            log("api failed host=${apiUrl.host}")
            return@withContext emptyList()
        }
        // Bad ids answer 200 with every url empty. That is a miss, not an error.
        val encrypted = payload.filterValues { it.url.isNotBlank() }
        log("api host=${apiUrl.host} providers=${payload.size} encrypted=${encrypted.size}")
        if (encrypted.isEmpty()) return@withContext emptyList()

        val sample = encrypted.values.first().url
        val embedHost = hostOf(embedUrl).orEmpty()
        val cachedEntry = cached?.takeIf { it.embedHost == embedHost }
        if (cachedEntry != null) {
            log("key=cache host=$embedHost bits=${cachedEntry.key.size * 8}")
        }
        val entry =
            cachedEntry
                ?: extractKey(embedUrl, sample, bruteOnly = false)
                ?: run {
                    log("key=missing host=$embedHost")
                    return@withContext emptyList()
                }
        cached = entry

        var streams = decryptVidrockStreams(encrypted, entry.key, entry.referer)
        log("decrypted=${streams.size}/${encrypted.size} bits=${entry.key.size * 8}")
        if (streams.isEmpty()) {
            // A deploy rotated the key, so the cached one is stale.
            log("rotation key rejected, re-extracting")
            cached = null
            val recovered =
                extractKey(embedUrl, sample, bruteOnly = true)
                    ?: run {
                        log("rotation recovery failed")
                        return@withContext emptyList()
                    }
            cached = recovered
            streams = decryptVidrockStreams(encrypted, recovered.key, recovered.referer)
            log("rotation recovered=${streams.size}/${encrypted.size}")
        }
        streams
    }

    private fun apiUrlFor(embedUrl: String): HttpUrl? {
        val embed = runCatching { embedUrl.toHttpUrl() }.getOrNull() ?: return null
        val path = apiPath(embedUrl) ?: return null
        return embed.newBuilder().encodedPath(path).query(null).fragment(null).build()
    }

    private suspend fun fetchProviders(apiUrl: HttpUrl): Map<String, VidrockProvider>? {
        val alternate = if (apiUrl.host == "vidrock.net") "vidrock.to" else "vidrock.net"
        for (host in listOf(apiUrl.host, alternate)) {
            val body = fetchText(apiUrl.newBuilder().host(host).build()) ?: continue
            val parsed = parseVidrockProviders(body) ?: continue
            if (parsed.isNotEmpty()) return parsed
        }
        return null
    }

    private suspend fun extractKey(
        embedUrl: String,
        sample: String,
        bruteOnly: Boolean
    ): CachedKey? {
        val page = fetch(embedUrl.toHttpUrl()) ?: run {
            log("page failed host=${hostOf(embedUrl)}")
            return null
        }
        val referer = pageOrigin(page.url)
        val embedHost = hostOf(embedUrl).orEmpty()
        val bundlePath = BUNDLE.find(page.text)?.value ?: run {
            log("bundle missing host=${page.url.host}")
            return null
        }
        // The bundle must come from the host the page finally landed on: vidrock.net redirects to
        // vidrock.to, and the relative asset path belongs to the redirect target.
        val bundleUrl = page.url.newBuilder().encodedPath(
            bundlePath
        ).query(null).fragment(null).build()
        val bundle = fetchText(bundleUrl) ?: run {
            log("bundle failed host=${bundleUrl.host}")
            return null
        }

        if (!bruteOnly) {
            VidrockKeyParser.findKey(bundle)?.let { key ->
                log("key=structural host=${bundleUrl.host} bits=${key.size * 8}")
                return CachedKey(embedHost, key, referer)
            }
        }

        val candidates = VidrockKeyParser.candidates(bundle)
        log("key=brute host=${bundleUrl.host} candidates=${candidates.size}")
        val key =
            candidates.firstOrNull { candidate ->
                runCatching { VidrockCrypto.decrypt(sample, candidate) }.isSuccess
            } ?: return null
        log("key=brute bits=${key.size * 8}")
        return CachedKey(embedHost, key, referer)
    }

    /** The final page origin, with a trailing slash, as a browser would send it in a Referer. */
    fun pageOrigin(pageUrl: HttpUrl): String =
        pageUrl.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()

    private suspend fun fetchText(url: HttpUrl): String? = fetch(url)?.text

    private suspend fun fetch(url: HttpUrl): Fetched? =
        suspendCancellableCoroutine { continuation ->
            val call =
                try {
                    client.newCall(
                        Request.Builder()
                            .url(url)
                            .get()
                            .header("User-Agent", Http.UA)
                            .header("Accept", "*/*")
                            .build()
                    )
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
                        val fetched =
                            runCatching {
                                response.use { result ->
                                    if (!result.isSuccessful) {
                                        null
                                    } else {
                                        Fetched(result.request.url, result.body.string())
                                    }
                                }
                            }
                                .getOrNull()
                        if (continuation.isActive) continuation.resume(fetched)
                    }
                }
            )
        }

    private fun hostOf(url: String): String? =
        runCatching { url.toHttpUrl().host.removePrefix("www.") }.getOrNull()

    /** Local unit tests have no Android logger; logging must never affect resolving. */
    private fun log(message: String) {
        runCatching { Log.d(TAG, message) }
    }

    private data class Fetched(val url: HttpUrl, val text: String)

    private data class CachedKey(val embedHost: String, val key: ByteArray, val referer: String)

    private val BUNDLE = Regex("/assets/index-[A-Za-z0-9_-]+\\.js")
    private const val TAG = "VidrockResolver"
    private const val CONNECT_SECONDS = 10L
    private const val READ_SECONDS = 20L
    private const val CALL_SECONDS = 30L
}

/** AES-256-GCM over the base64url tokens vidrock returns: 12-byte IV, then ciphertext and tag. */
internal object VidrockCrypto {
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun decrypt(token: String, key: ByteArray): String {
        val raw = VidrockKeyParser.base64Url(token)
        require(raw.size >= IV_BYTES + TAG_BITS / 8) { "ciphertext too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES)
        )
        return cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES).decodeToString()
    }
}
