package cx.miruro.app.data.embed

import android.util.Log
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

internal const val VIDZEE_API_BASE = "https://core.vidzee.wtf"
internal const val VIDZEE_ORIGIN = "https://player.vidzee.wtf"
internal const val VIDZEE_REFERER = "https://player.vidzee.wtf/"

internal data class VidzeeRoute(
    val mediaType: String,
    val tmdbId: String,
    val season: Int = 1,
    val episode: Int = 1
)

internal data class VidzeeServer(val id: String, val label: String)

internal data class VidzeeStreamData(
    val url: String,
    val language: String,
    val headers: Map<String, String>
)

@Serializable
internal data class VidzeeStreamDto(
    val url: String? = null,
    val language: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val error: String? = null,
    val c: String? = null
)

private val vidzeeJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

internal fun parseVidzeeRoute(embedUrl: String): VidzeeRoute? {
    val raw =
        runCatching { embedUrl.toHttpUrl().pathSegments }.getOrNull()?.filter { it.isNotBlank() }
            ?: return null
    val segments = if (raw.firstOrNull() == "embed") raw.drop(1) else raw
    return when {
        segments.size >= 2 && segments[0] == "movie" -> {
            val id = segments[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
            VidzeeRoute(mediaType = "movie", tmdbId = id.toString())
        }

        segments.size >= 4 && segments[0] == "tv" -> {
            val id = segments[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
            val season = segments[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
            val episode = segments[3].toIntOrNull()?.takeIf { it > 0 } ?: return null
            VidzeeRoute(
                mediaType = "tv",
                tmdbId = id.toString(),
                season = season,
                episode = episode
            )
        }

        else -> null
    }
}

/** Server list in the player's display order; Acme children appear only when languages exist. */
internal fun vidzeeServers(languages: List<String>): List<VidzeeServer> {
    val fixedBefore =
        listOf(
            VidzeeServer("peak", "Peak"),
            VidzeeServer("dcloud", "Dcloud")
        )
    val acme =
        languages
            .mapNotNull { raw ->
                val language = raw.trim()
                if (language.isBlank()) {
                    null
                } else {
                    VidzeeServer("v4:$language", "Acme · $language")
                }
            }
            .distinctBy { it.id }
    val fixedAfter =
        listOf(
            VidzeeServer("tik", "TCloud"),
            VidzeeServer("v6:Hindi", "Hindi"),
            VidzeeServer("v6:English", "English")
        )
    return fixedBefore + acme + fixedAfter
}

internal fun vidzeeLanguagesUrl(route: VidzeeRoute): HttpUrl {
    val path =
        if (route.mediaType == "movie") {
            "streams/languages/movie/${route.tmdbId}"
        } else {
            "streams/languages/tv/${route.tmdbId}/${route.season}/${route.episode}"
        }
    return "$VIDZEE_API_BASE/$path".toHttpUrl()
}

internal fun vidzeeStreamUrl(route: VidzeeRoute, serverId: String): HttpUrl {
    val path =
        if (route.mediaType == "movie") {
            "streams/movie/${route.tmdbId}"
        } else {
            "streams/tv/${route.tmdbId}/${route.season}/${route.episode}"
        }
    // The site adds e=1, which returns WASM-encrypted stream data; omitting e keeps plain JSON.
    return "$VIDZEE_API_BASE/$path".toHttpUrl().newBuilder().addQueryParameter(
        "s",
        serverId
    ).build()
}

internal fun parseVidzeeLanguages(body: String): List<String> {
    if (body.isBlank()) return emptyList()
    val root = runCatching { vidzeeJson.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
    val array =
        when (root) {
            is JsonArray -> root
            is JsonObject -> root["languages"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
    return array
        .mapNotNull { element ->
            val primitive = element as? JsonPrimitive ?: return@mapNotNull null
            if (!primitive.isString) return@mapNotNull null
            primitive.content.trim().takeIf { it.isNotEmpty() }
        }
        .distinct()
}

internal fun parseVidzeeStream(body: String): VidzeeStreamData? {
    if (body.isBlank()) return null
    val dto =
        runCatching { vidzeeJson.decodeFromString<VidzeeStreamDto>(body) }.getOrNull()
            ?: return null
    val url = dto.url?.trim().orEmpty()
    if (!url.startsWith("http://") && !url.startsWith("https://")) return null
    val language = dto.language?.trim().orEmpty().ifBlank { "Auto" }
    val headers =
        dto.headers
            .mapKeys { it.key.trim() }
            .filterKeys { it.isNotEmpty() }
            .filterValues { it.isNotBlank() }
    return VidzeeStreamData(url = url, language = language, headers = headers)
}

internal fun mergeVidzeeHeaders(streamHeaders: Map<String, String>): Map<String, String> {
    val merged = LinkedHashMap<String, String>()
    merged["Origin"] = VIDZEE_ORIGIN
    merged["Referer"] = VIDZEE_REFERER
    for ((rawName, rawValue) in streamHeaders) {
        val name = rawName.trim()
        val value = rawValue.trim()
        if (name.isEmpty() || value.isEmpty()) continue
        val existing = merged.keys.firstOrNull { it.equals(name, ignoreCase = true) }
        if (existing != null) merged.remove(existing)
        merged[name] = value
    }
    return merged
}

internal fun vidzeeEmbed(
    server: VidzeeServer,
    data: VidzeeStreamData,
    label: String
): ResolvedEmbed = ResolvedEmbed(
    url = data.url,
    headers = mergeVidzeeHeaders(data.headers),
    provider = if (label.isBlank()) server.label else "$label · ${server.label}",
    server = server.id,
    language = data.language
)

internal suspend fun resolveVidzee(
    embedUrl: String,
    label: String,
    fetch: suspend (HttpUrl) -> ProviderResponse?,
    languageTimeoutMs: Long = VIDZEE_LANGUAGE_TIMEOUT_MS,
    serverConcurrency: Int = VIDZEE_SERVER_CONCURRENCY
): List<ResolvedEmbed> = coroutineScope {
    val route = parseVidzeeRoute(embedUrl) ?: return@coroutineScope emptyList()
    val permits = Semaphore(serverConcurrency)
    val languagesDeferred = async {
        val response =
            withTimeoutOrNull(languageTimeoutMs) {
                fetchVidzeeSafely(fetch, vidzeeLanguagesUrl(route))
            }
        if (response != null && response.status in 200..299) {
            parseVidzeeLanguages(response.body)
        } else {
            emptyList()
        }
    }
    val fixedResults = fetchVidzeeServers(vidzeeServers(emptyList()), route, fetch, permits)
    val languages = languagesDeferred.await()
    val acmeServers = vidzeeServers(languages).filter { it.id.startsWith("v4:") }
    val acmeResults = fetchVidzeeServers(acmeServers, route, fetch, permits)
    val results = fixedResults + acmeResults
    vidzeeServers(languages).mapNotNull { server ->
        val data = results[server.id] ?: return@mapNotNull null
        vidzeeEmbed(server, data, label)
    }
}

internal object VidzeeResolver {
    private val client =
        OkHttpClient.Builder()
            .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

    fun supports(embedUrl: String): Boolean {
        val host = runCatching { embedUrl.toHttpUrl().host }.getOrNull() ?: return false
        return host == "player.vidzee.wtf"
    }

    suspend fun resolve(embedUrl: String, label: String): List<ResolvedEmbed> =
        withContext(Dispatchers.IO) {
            val streams =
                resolveVidzee(embedUrl, label, { url -> fetchProvider(client, url) })
            log("host=${hostOf(embedUrl)} sources=${streams.size}")
            streams
        }

    private fun hostOf(url: String): String? = runCatching { url.toHttpUrl().host }.getOrNull()

    /** Local unit tests have no Android logger; logging must never affect resolving. */
    private fun log(message: String) {
        runCatching { Log.d(TAG, message) }
    }

    private const val TAG = "VidzeeResolver"
    private const val CONNECT_SECONDS = 6L
    private const val READ_SECONDS = 10L
    private const val CALL_SECONDS = 12L
}

private suspend fun fetchVidzeeServers(
    servers: List<VidzeeServer>,
    route: VidzeeRoute,
    fetch: suspend (HttpUrl) -> ProviderResponse?,
    permits: Semaphore
): Map<String, VidzeeStreamData> = coroutineScope {
    if (servers.isEmpty()) return@coroutineScope emptyMap()
    servers
        .map { server ->
            async {
                permits.withPermit {
                    val response = fetchVidzeeSafely(fetch, vidzeeStreamUrl(route, server.id))
                    val data =
                        if (response != null && response.status in 200..299) {
                            parseVidzeeStream(response.body)
                        } else {
                            null
                        }
                    server.id to data
                }
            }
        }
        .awaitAll()
        .mapNotNull { (id, data) -> data?.let { id to it } }
        .toMap()
}

private suspend fun fetchVidzeeSafely(
    fetch: suspend (HttpUrl) -> ProviderResponse?,
    url: HttpUrl
): ProviderResponse? = try {
    fetch(url)
} catch (cancel: CancellationException) {
    throw cancel
} catch (_: Exception) {
    null
}

private const val VIDZEE_LANGUAGE_TIMEOUT_MS = 3_000L
private const val VIDZEE_SERVER_CONCURRENCY = 4
