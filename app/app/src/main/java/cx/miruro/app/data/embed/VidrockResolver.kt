package cx.miruro.app.data.embed

import cx.miruro.app.data.Http
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** One decrypted playlist, named by the server that published it in the API response. */
internal data class VidrockStream(
    val server: String,
    val language: String,
    val type: String,
    val url: String
)

/**
 * Reads vidrock's provider JSON directly. The JSON holds AES-GCM encrypted playlist URLs; the key
 * sits in the site bundle and changes when the site deploys, so it is extracted once per run and
 * re-extracted when a decrypt fails. No WebView, cookies or special headers are involved.
 */
internal object VidrockResolver {

    private val client =
        OkHttpClient.Builder()
            .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var cachedKey: ByteArray? = null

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
        val apiUrl = apiUrlFor(embedUrl) ?: return@withContext emptyList()
        val payload = fetchProviders(apiUrl) ?: return@withContext emptyList()
        // Bad ids answer 200 with every url empty. That is a miss, not an error.
        val encrypted = payload.entries.filter { it.value.url.isNotBlank() }
        if (encrypted.isEmpty()) return@withContext emptyList()

        val sample = encrypted.first().value.url
        var key = cachedKey ?: extractKey(embedUrl, sample, bruteOnly = false)
        if (key == null) return@withContext emptyList()
        cachedKey = key

        var streams = decryptAll(encrypted, key)
        if (streams.isEmpty()) {
            // A deploy rotated the key, so the cached one is stale.
            cachedKey = null
            key = extractKey(embedUrl, sample, bruteOnly = true)
                ?: return@withContext emptyList()
            cachedKey = key
            streams = decryptAll(encrypted, key)
        }
        streams
    }

    private fun apiUrlFor(embedUrl: String): HttpUrl? {
        val embed = runCatching { embedUrl.toHttpUrl() }.getOrNull() ?: return null
        val path = apiPath(embedUrl) ?: return null
        return embed.newBuilder().encodedPath(path).query(null).fragment(null).build()
    }

    private fun fetchProviders(apiUrl: HttpUrl): Map<String, VidrockProvider>? {
        val alternate = if (apiUrl.host == "vidrock.net") "vidrock.to" else "vidrock.net"
        for (host in listOf(apiUrl.host, alternate)) {
            val body = fetchText(apiUrl.newBuilder().host(host).build()) ?: continue
            val parsed =
                runCatching { json.decodeFromString<Map<String, VidrockProvider>>(body) }
                    .getOrNull()
                    ?: continue
            if (parsed.isNotEmpty()) return parsed
        }
        return null
    }

    private fun decryptAll(
        entries: List<Map.Entry<String, VidrockProvider>>,
        key: ByteArray
    ): List<VidrockStream> = entries.mapNotNull { (server, provider) ->
        runCatching { VidrockCrypto.decrypt(provider.url, key) }
            .getOrNull()
            ?.takeIf { it.startsWith("http") }
            ?.let { VidrockStream(server, provider.language, provider.type, it) }
    }

    private fun extractKey(embedUrl: String, sample: String, bruteOnly: Boolean): ByteArray? {
        val page = fetchText(embedUrl.toHttpUrl()) ?: return null
        val bundlePath = BUNDLE.find(page)?.value ?: return null
        val base = embedUrl.toHttpUrl()
        val bundleUrl = base.newBuilder().encodedPath(bundlePath).query(null).fragment(null).build()
        val bundle = fetchText(bundleUrl) ?: return null

        if (!bruteOnly) VidrockKeyParser.findKey(bundle)?.let { return it }
        return VidrockKeyParser.candidates(bundle).firstOrNull { candidate ->
            runCatching { VidrockCrypto.decrypt(sample, candidate) }.isSuccess
        }
    }

    private fun fetchText(url: HttpUrl): String? = runCatching {
        val request =
            Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", Http.UA)
                .header("Accept", "*/*")
                .build()
        client.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body.string() else null
        }
    }.getOrNull()

    private fun hostOf(url: String): String? =
        runCatching { url.toHttpUrl().host.removePrefix("www.") }.getOrNull()

    @Serializable
    private data class VidrockProvider(
        val url: String = "",
        val language: String = "",
        val type: String = ""
    )

    private val BUNDLE = Regex("/assets/index-[A-Za-z0-9_-]+\\.js")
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
