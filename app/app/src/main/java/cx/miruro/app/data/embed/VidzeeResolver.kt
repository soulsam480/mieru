package cx.miruro.app.data.embed

import android.util.Log
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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

internal data class VidzeeServerOutcome(
    val server: VidzeeServer,
    val data: VidzeeStreamData?,
    val status: Int?,
    val attempts: Int,
    val reason: String
) {
    val found: Boolean get() = data != null
}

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
    languageRetryDelayMs: Long = VIDZEE_LANGUAGE_RETRY_DELAY_MS,
    serverRetryDelayMs: Long = VIDZEE_SERVER_RETRY_DELAY_MS,
    serverConcurrency: Int = VIDZEE_SERVER_CONCURRENCY,
    onLog: (String) -> Unit = {}
): List<ResolvedEmbed> = coroutineScope {
    val route = parseVidzeeRoute(embedUrl) ?: return@coroutineScope emptyList()
    val permits = Semaphore(serverConcurrency)
    val languagesDeferred = async {
        fetchVidzeeLanguages(route, fetch, languageTimeoutMs, languageRetryDelayMs)
    }
    val fixedOutcomes =
        fetchVidzeeServers(
            vidzeeServers(emptyList()),
            route,
            fetch,
            permits,
            serverRetryDelayMs
        )
    fixedOutcomes.forEach { outcome -> onLog(serverOutcomeLog(outcome)) }
    val languages = languagesDeferred.await()
    onLog("languages count=${languages.size}")
    val acmeServers = vidzeeServers(languages).filter { it.id.startsWith("v4:") }
    val acmeOutcomes =
        fetchVidzeeServers(acmeServers, route, fetch, permits, serverRetryDelayMs)
    acmeOutcomes.forEach { outcome -> onLog(serverOutcomeLog(outcome)) }
    val allOutcomes = fixedOutcomes + acmeOutcomes
    if (allOutcomes.isNotEmpty()) onLog(serverSummaryLog(allOutcomes))
    val results =
        allOutcomes
            .mapNotNull { outcome -> outcome.data?.let { outcome.server.id to it } }
            .toMap()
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
                resolveVidzee(
                    embedUrl = embedUrl,
                    label = label,
                    fetch = { url -> fetchProvider(client, url) },
                    onLog = { message -> log(message) }
                )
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

private suspend fun fetchVidzeeLanguages(
    route: VidzeeRoute,
    fetch: suspend (HttpUrl) -> ProviderResponse?,
    timeoutMs: Long,
    retryDelayMs: Long
): List<String> = withTimeoutOrNull(timeoutMs) {
    val url = vidzeeLanguagesUrl(route)
    val first = fetchVidzeeSafely(fetch, url)
    if (first == null) {
        if (retryDelayMs > 0) delay(retryDelayMs)
        val retry = fetchVidzeeSafely(fetch, url)
        return@withTimeoutOrNull if (retry != null && retry.status in 200..299) {
            parseVidzeeLanguages(retry.body)
        } else {
            emptyList()
        }
    }
    if (first.status in 200..299) {
        return@withTimeoutOrNull parseVidzeeLanguages(first.body)
    }
    if (first.status !in RETRYABLE_STATUS_RANGE) return@withTimeoutOrNull emptyList()
    if (retryDelayMs > 0) delay(retryDelayMs)
    val retry = fetchVidzeeSafely(fetch, url)
    if (retry != null && retry.status in 200..299) {
        parseVidzeeLanguages(retry.body)
    } else {
        emptyList()
    }
} ?: emptyList()

private suspend fun fetchVidzeeServers(
    servers: List<VidzeeServer>,
    route: VidzeeRoute,
    fetch: suspend (HttpUrl) -> ProviderResponse?,
    permits: Semaphore,
    retryDelayMs: Long
): List<VidzeeServerOutcome> = coroutineScope {
    if (servers.isEmpty()) return@coroutineScope emptyList()
    servers
        .map { server ->
            async { permits.withPermit { fetchVidzeeServer(server, route, fetch, retryDelayMs) } }
        }
        .awaitAll()
}

private suspend fun fetchVidzeeServer(
    server: VidzeeServer,
    route: VidzeeRoute,
    fetch: suspend (HttpUrl) -> ProviderResponse?,
    retryDelayMs: Long
): VidzeeServerOutcome {
    var attempts = 0
    var lastStatus: Int? = null
    var lastReason = "network-error"
    while (attempts < MAX_SERVER_ATTEMPTS) {
        attempts += 1
        val response = fetchVidzeeSafely(fetch, vidzeeStreamUrl(route, server.id))
        if (response == null) {
            lastStatus = null
            lastReason = "network-error"
        } else {
            lastStatus = response.status
            if (response.status in 200..299) {
                val data = parseVidzeeStream(response.body)
                if (data != null) {
                    return VidzeeServerOutcome(server, data, response.status, attempts, "found")
                }
                return VidzeeServerOutcome(
                    server,
                    null,
                    response.status,
                    attempts,
                    classifyStreamFailure(response.body)
                )
            }
            if (response.status !in RETRYABLE_STATUS_RANGE) {
                return VidzeeServerOutcome(
                    server,
                    null,
                    response.status,
                    attempts,
                    "http-${response.status}"
                )
            }
            lastReason = "http-${response.status}"
        }
        if (attempts < MAX_SERVER_ATTEMPTS && retryDelayMs > 0) delay(retryDelayMs)
    }
    return VidzeeServerOutcome(server, null, lastStatus, attempts, lastReason)
}

private fun classifyStreamFailure(body: String): String {
    val trimmed = body.trim()
    return when {
        trimmed.isEmpty() -> "empty"
        trimmed.contains("\"c\"") && !trimmed.contains("\"url\"") -> "encrypted"
        trimmed.contains("\"error\"") -> "error-json"
        else -> "parse-failed"
    }
}

private fun serverOutcomeLog(outcome: VidzeeServerOutcome): String {
    val outcomeKind = if (outcome.found) "found" else "skipped"
    val reason = if (outcome.found) "" else " reason=${outcome.reason}"
    return "server=${outcome.server.id} outcome=$outcomeKind " +
        "status=${outcome.status ?: "-"} attempts=${outcome.attempts}$reason"
}

private fun serverSummaryLog(outcomes: List<VidzeeServerOutcome>): String {
    val reasons =
        outcomes
            .groupingBy { it.reason }
            .eachCount()
            .toSortedMap()
            .entries
            .joinToString(",") { "${it.key}=${it.value}" }
    val found = outcomes.count { it.found }
    return "servers=${outcomes.size} found=$found skipped=${outcomes.size - found} " +
        "reasons=$reasons"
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

private const val VIDZEE_LANGUAGE_TIMEOUT_MS = 8_000L
private const val VIDZEE_LANGUAGE_RETRY_DELAY_MS = 150L
private const val VIDZEE_SERVER_RETRY_DELAY_MS = 250L
private const val VIDZEE_SERVER_CONCURRENCY = 4
private const val MAX_SERVER_ATTEMPTS = 2
private val RETRYABLE_STATUS_RANGE = 500..599
