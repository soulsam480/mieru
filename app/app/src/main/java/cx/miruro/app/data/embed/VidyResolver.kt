package cx.miruro.app.data.embed

import android.util.Log
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

internal const val VIDY_REFERER = "https://www.vidy.st/"
internal const val VIDY_API_BASE = "https://api.wecollege.net"
internal const val VIDY_DB_BASE = "https://db.wecollege.net/3"
internal const val VIDY_ACCEPT_LANGUAGE = "en-US,en;q=0.9"

internal val VIDY_HEADERS: Map<String, String> =
    mapOf(
        "Accept-Language" to VIDY_ACCEPT_LANGUAGE,
        "Referer" to VIDY_REFERER,
        "Accept" to "*/*"
    )

/** The movie/tv route parsed from a vidy.st embed URL. */
internal data class VidyRoute(
    val mediaType: String,
    val tmdbId: String,
    val season: Int = 1,
    val episode: Int = 1
)

internal data class VidyMetadata(
    val title: String,
    val originalTitle: String,
    val year: String,
    val imdbId: String,
    val titleGerman: String
)

/** One server from the vidy player config, including its request quirks. */
internal data class VidyServer(
    val name: String,
    val language: String,
    val flag: String,
    val languageParam: String = "",
    val useOriginalAltTitle: Boolean = false,
    val useGermanAltTitle: Boolean = false,
    val qualityFilter: String = ""
) {
    val id: String get() = name.lowercase()
}

internal val VIDY_SERVERS: List<VidyServer> =
    listOf(
        VidyServer("Miami", "English", FLAG_US),
        VidyServer("Boise", "English", FLAG_US),
        VidyServer("Nashville", "English", FLAG_US, useOriginalAltTitle = true),
        VidyServer("Chicago", "English", FLAG_US, useOriginalAltTitle = true),
        VidyServer("Vegas", "English", FLAG_US),
        VidyServer("Reno", "English", FLAG_US),
        VidyServer("Oakland", "English", FLAG_US),
        VidyServer("Seattle", "English", FLAG_US),
        VidyServer("Phoenix", "English", FLAG_US),
        VidyServer("Atlanta", "English", FLAG_US),
        VidyServer("Portland", "English", FLAG_US),
        VidyServer("Austin", "English", FLAG_US, qualityFilter = "English"),
        VidyServer("Dallas", "English", FLAG_US),
        VidyServer("Munich", "German", FLAG_DE, languageParam = "german"),
        VidyServer("Berlin", "German", FLAG_DE, useGermanAltTitle = true),
        VidyServer("Paris", "French", FLAG_FR),
        VidyServer("Delhi", "Hindi", FLAG_IN, qualityFilter = "Hindi"),
        VidyServer("Cancun", "Spanish", FLAG_MX)
    )

@Serializable
internal data class VidySource(val quality: String = "", val url: String = "")

@Serializable
internal data class VidyPayload(
    val sources: List<VidySource> = emptyList(),
    val playlist: String = ""
)

@Serializable
internal data class VidySeedDto(val seed: String = "", val ttlMs: Long = 30_000L)

@Serializable
internal data class VidyExternalIdsDto(@SerialName("imdb_id") val imdbId: String? = null)

@Serializable
internal data class VidyTranslationDataDto(val title: String? = null, val name: String? = null)

@Serializable
internal data class VidyTranslationDto(
    @SerialName("iso_639_1") val iso6391: String? = null,
    val data: VidyTranslationDataDto? = null
)

@Serializable
internal data class VidyTranslationsDto(val translations: List<VidyTranslationDto> = emptyList())

@Serializable
internal data class VidyMetadataDto(
    val id: Long? = null,
    val title: String? = null,
    val name: String? = null,
    @SerialName("original_title") val originalTitle: String? = null,
    @SerialName("original_name") val originalName: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("imdb_id") val imdbId: String? = null,
    @SerialName("external_ids") val externalIds: VidyExternalIdsDto? = null,
    val translations: VidyTranslationsDto? = null
)

private val vidyJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

internal fun parseVidyRoute(embedUrl: String): VidyRoute? {
    val segments =
        runCatching { embedUrl.toHttpUrl().pathSegments }.getOrNull()?.filter { it.isNotBlank() }
            ?: return null
    return when {
        segments.size >= 2 && segments[0] == "movie" -> {
            val id = segments[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
            VidyRoute(mediaType = "movie", tmdbId = id.toString())
        }

        segments.size >= 4 && segments[0] == "tv" -> {
            val id = segments[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
            val season = segments[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
            val episode = segments[3].toIntOrNull()?.takeIf { it > 0 } ?: return null
            VidyRoute(
                mediaType = "tv",
                tmdbId = id.toString(),
                season = season,
                episode = episode
            )
        }

        else -> null
    }
}

internal fun parseVidyMetadata(body: String, mediaType: String): VidyMetadata? {
    if (body.isBlank()) return null
    val dto =
        runCatching { vidyJson.decodeFromString<VidyMetadataDto>(body) }.getOrNull() ?: return null
    val isMovie = mediaType == "movie"
    val rawTitle = if (isMovie) dto.title else dto.name
    val rawOriginal = if (isMovie) dto.originalTitle else dto.originalName
    val original = rawOriginal.orEmpty().trim()
    val title = rawTitle.orEmpty().trim().ifBlank { original }
    if (title.isBlank()) return null
    val date = if (isMovie) dto.releaseDate else dto.firstAirDate
    val year = date.orEmpty().trim().take(4).toIntOrNull()?.toString().orEmpty()
    val imdb = (dto.imdbId ?: dto.externalIds?.imdbId).orEmpty().trim()
    val german =
        dto.translations
            ?.translations
            ?.firstOrNull { it.iso6391 == "de" }
            ?.data
            ?.let { it.title ?: it.name }
            .orEmpty()
            .trim()
    return VidyMetadata(
        title = title,
        originalTitle = original.ifBlank { title },
        year = year,
        imdbId = imdb,
        titleGerman = german
    )
}

internal fun vidySeedUrl(mediaId: String): HttpUrl =
    "$VIDY_API_BASE/seed".toHttpUrl().newBuilder().addQueryParameter("mediaId", mediaId).build()

internal fun vidyMetadataUrl(route: VidyRoute): HttpUrl =
    "$VIDY_DB_BASE/${route.mediaType}/${route.tmdbId}"
        .toHttpUrl()
        .newBuilder()
        .addQueryParameter("append_to_response", "external_ids,translations")
        .addQueryParameter("language", "en")
        .build()

internal fun vidySourceParams(
    server: VidyServer,
    meta: VidyMetadata,
    route: VidyRoute,
    seed: String
): Map<String, String> {
    val params = LinkedHashMap<String, String>()
    val title = meta.title.ifBlank { meta.originalTitle }
    params["title"] = title
    params["mediaType"] = route.mediaType
    if (meta.year.isNotBlank()) params["year"] = meta.year
    params["episodeId"] = route.episode.toString()
    params["seasonId"] = route.season.toString()
    params["tmdbId"] = route.tmdbId
    if (meta.imdbId.isNotBlank()) params["imdbId"] = meta.imdbId
    when {
        server.useOriginalAltTitle ->
            meta.originalTitle
                .takeIf { it.isNotBlank() && it != title }
                ?.let { params["altTitle"] = it }

        server.useGermanAltTitle ->
            meta.titleGerman.takeIf { it.isNotBlank() }?.let { params["altTitle"] = it }
    }
    if (server.languageParam.isNotBlank()) params["language"] = server.languageParam
    params["seed"] = seed
    return params
}

internal fun vidySourcesUrl(
    server: VidyServer,
    meta: VidyMetadata,
    route: VidyRoute,
    seed: String
): HttpUrl {
    val builder = "$VIDY_API_BASE/${server.id}/sources".toHttpUrl().newBuilder()
    vidySourceParams(server, meta, route, seed).forEach { (name, value) ->
        builder.addQueryParameter(name, value)
    }
    return builder.build()
}

internal fun parseVidySeed(body: String): VidySeedDto? {
    if (body.isBlank()) return null
    val dto =
        runCatching { vidyJson.decodeFromString<VidySeedDto>(body) }.getOrNull() ?: return null
    return dto.takeIf { it.seed.isNotBlank() }
}

internal fun parseVidyPayload(body: String): VidyPayload? {
    if (body.isBlank()) return null
    return runCatching { vidyJson.decodeFromString<VidyPayload>(body) }.getOrNull()
}

internal fun vidyEmbeds(
    server: VidyServer,
    payload: VidyPayload,
    label: String
): List<ResolvedEmbed> {
    val headers = mapOf("Referer" to VIDY_REFERER)
    val provider = providerWithServer(label, server.name)
    val playlist =
        payload.playlist.trim().takeIf { it.startsWith("http://") || it.startsWith("https://") }
    val sources =
        payload.sources
            .map { VidySource(quality = it.quality.trim(), url = it.url.trim()) }
            .filter { it.url.startsWith("http://") || it.url.startsWith("https://") }
            .filter { server.qualityFilter.isBlank() || it.quality == server.qualityFilter }
            .distinctBy { it.url }
    val qualities = uniqueVidyQualities(sources)
    val master =
        playlist?.let { url ->
            ResolvedEmbed(
                url = url,
                headers = headers,
                provider = provider,
                server = server.name,
                language = server.language,
                flag = server.flag,
                qualities = qualities
            )
        }
    if (qualities.isEmpty()) return listOfNotNull(master)
    val discrete =
        qualities.map { quality ->
            ResolvedEmbed(
                url = quality.url,
                headers = headers,
                provider = qualityProviderLabel(provider, quality.label),
                server = server.name,
                language = server.language,
                flag = server.flag,
                quality = quality.label,
                qualities = qualities
            )
        }
    return listOfNotNull(master) + discrete
}

private fun uniqueVidyQualities(sources: List<VidySource>): List<StreamQuality> {
    val parsed =
        sources.mapIndexed { index, source ->
            val raw = source.quality.trim()
            val resolution = parseResolution(raw)
            val label =
                resolution?.first?.takeIf { it.isNotBlank() }
                    ?: raw.ifBlank { "Quality ${index + 1}" }
            StreamQuality(
                label = label,
                url = source.url,
                height = resolution?.second ?: 0
            )
        }
    return uniqueQualityLabels(parsed)
}

internal class VidySeedStore(private val clock: () -> Long = System::currentTimeMillis) {
    private data class Entry(val seed: String, val expiresAt: Long)

    private val entries = ConcurrentHashMap<String, Entry>()

    fun get(mediaId: String, now: Long = clock()): String? {
        val entry = entries[mediaId] ?: return null
        return entry.seed.takeIf { entry.expiresAt - SEED_REFRESH_MARGIN_MS > now }
    }

    fun put(mediaId: String, seed: String, ttlMs: Long, now: Long = clock()) {
        entries[mediaId] = Entry(seed, now + ttlMs.coerceAtLeast(0L))
    }

    fun remove(mediaId: String) {
        entries.remove(mediaId)
    }

    private companion object {
        const val SEED_REFRESH_MARGIN_MS = 5_000L
    }
}

private sealed interface VidyFetchOutcome {
    data class Success(val payload: VidyPayload) : VidyFetchOutcome

    data object Unauthorized : VidyFetchOutcome

    data object Failed : VidyFetchOutcome
}

internal suspend fun resolveVidy(
    embedUrl: String,
    label: String,
    fetch: suspend (HttpUrl, Map<String, String>) -> ProviderResponse?,
    seedStore: VidySeedStore = VidySeedStore(),
    now: () -> Long = System::currentTimeMillis,
    serverConcurrency: Int = VIDY_SERVER_CONCURRENCY
): List<ResolvedEmbed> = coroutineScope {
    val route = parseVidyRoute(embedUrl) ?: return@coroutineScope emptyList()
    val metaResponse = fetchVidy(fetch, vidyMetadataUrl(route))
    if (metaResponse == null || metaResponse.status !in 200..299) {
        return@coroutineScope emptyList()
    }
    val meta =
        parseVidyMetadata(metaResponse.body, route.mediaType) ?: return@coroutineScope emptyList()
    val seed =
        loadVidySeed(route.tmdbId, fetch, seedStore, now) ?: return@coroutineScope emptyList()
    val permits = Semaphore(serverConcurrency)
    val first = fetchVidyServers(VIDY_SERVERS, route, meta, seed, fetch, permits)
    val results =
        if (first.values.any { it is VidyFetchOutcome.Unauthorized }) {
            seedStore.remove(route.tmdbId)
            val fresh = loadVidySeed(route.tmdbId, fetch, seedStore, now)
            if (fresh == null) {
                first
            } else {
                val retryServers = VIDY_SERVERS.filter {
                    first[it.id] is VidyFetchOutcome.Unauthorized
                }
                first + fetchVidyServers(retryServers, route, meta, fresh, fetch, permits)
            }
        } else {
            first
        }
    VIDY_SERVERS.flatMap { server ->
        val payload = (results[server.id] as? VidyFetchOutcome.Success)?.payload
            ?: return@flatMap emptyList()
        vidyEmbeds(server, payload, label)
    }
}

internal object VidyResolver {
    private val client =
        OkHttpClient.Builder()
            .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

    private val seeds = VidySeedStore()

    fun supports(embedUrl: String): Boolean {
        val host =
            runCatching { embedUrl.toHttpUrl().host.removePrefix("www.") }.getOrNull()
                ?: return false
        return host == "vidy.st"
    }

    suspend fun resolve(embedUrl: String, label: String): List<ResolvedEmbed> =
        withContext(Dispatchers.IO) {
            val streams =
                resolveVidy(embedUrl, label, { url, headers ->
                    fetchProvider(client, url, headers)
                }, seeds)
            log("host=${hostOf(embedUrl)} sources=${streams.size}")
            streams
        }

    private fun hostOf(url: String): String? = runCatching { url.toHttpUrl().host }.getOrNull()

    /** Local unit tests have no Android logger; logging must never affect resolving. */
    private fun log(message: String) {
        runCatching { Log.d(TAG, message) }
    }

    private const val TAG = "VidyResolver"
    private const val CONNECT_SECONDS = 6L
    private const val READ_SECONDS = 10L
    private const val CALL_SECONDS = 12L
}

private suspend fun loadVidySeed(
    mediaId: String,
    fetch: suspend (HttpUrl, Map<String, String>) -> ProviderResponse?,
    store: VidySeedStore,
    now: () -> Long
): String? {
    store.get(mediaId, now())?.let { return it }
    val response = fetchVidy(fetch, vidySeedUrl(mediaId)) ?: return null
    if (response.status !in 200..299) return null
    val dto = parseVidySeed(response.body) ?: return null
    store.put(mediaId, dto.seed, dto.ttlMs, now())
    return dto.seed
}

private suspend fun fetchVidyServers(
    servers: List<VidyServer>,
    route: VidyRoute,
    meta: VidyMetadata,
    seed: String,
    fetch: suspend (HttpUrl, Map<String, String>) -> ProviderResponse?,
    permits: Semaphore
): Map<String, VidyFetchOutcome> = coroutineScope {
    if (servers.isEmpty()) return@coroutineScope emptyMap()
    servers
        .map { server ->
            async {
                permits.withPermit {
                    server.id to fetchVidyServer(server, route, meta, seed, fetch)
                }
            }
        }
        .awaitAll()
        .toMap()
}

private suspend fun fetchVidyServer(
    server: VidyServer,
    route: VidyRoute,
    meta: VidyMetadata,
    seed: String,
    fetch: suspend (HttpUrl, Map<String, String>) -> ProviderResponse?
): VidyFetchOutcome {
    val response =
        fetchVidy(fetch, vidySourcesUrl(server, meta, route, seed))
            ?: return VidyFetchOutcome.Failed
    if (response.status == 401) return VidyFetchOutcome.Unauthorized
    if (response.status !in 200..299) return VidyFetchOutcome.Failed
    val body = response.body.trim()
    if (body.isEmpty() || body.startsWith("{")) return VidyFetchOutcome.Failed
    val plain =
        runCatching { VidyCrypto.decrypt(body, seed, route.tmdbId) }.getOrNull()
            ?: return VidyFetchOutcome.Failed
    val payload = parseVidyPayload(plain) ?: return VidyFetchOutcome.Failed
    if (payload.sources.isEmpty() && payload.playlist.isBlank()) return VidyFetchOutcome.Failed
    return VidyFetchOutcome.Success(payload)
}

private suspend fun fetchVidy(
    fetch: suspend (HttpUrl, Map<String, String>) -> ProviderResponse?,
    url: HttpUrl
): ProviderResponse? = try {
    fetch(url, VIDY_HEADERS)
} catch (cancel: CancellationException) {
    throw cancel
} catch (_: Exception) {
    null
}

/** Decryptor ported byte-for-byte from the vidy player bundle's mvm1 scheme. */
internal object VidyCrypto {
    private val MIX =
        intArrayOf(
            1116352408,
            1899447441,
            3049323471L.toInt(),
            3921009573L.toInt(),
            961987163,
            1508970993,
            2453635748L.toInt(),
            2870763221L.toInt(),
            3624381080L.toInt(),
            310598401,
            607225278,
            1426881987,
            1925078388,
            2162078206L.toInt(),
            2614888103L.toInt(),
            3248222580L.toInt()
        )
    private val MAGIC = byteArrayOf(109, 118, 109, 49)
    private val GOLDEN = 2654435769L.toInt()
    private val FNV_OFFSET = 2166136261L.toInt()
    private val ACC_SEED = 2779096485L.toInt()

    fun decrypt(ciphertext: String, seed: String, mediaId: String): String {
        val raw = decodeBase64Url(ciphertext)
        require(raw.size >= MAGIC.size) { "decrypt failed: payload too short" }
        val mediaIdWord = mediaId.toLongOrNull()?.toInt() ?: 0
        val stream = keystream(seed, mediaIdWord, raw.size)
        for (index in raw.indices) {
            raw[index] = (raw[index].toInt() xor stream[index].toInt()).toByte()
        }
        for (index in MAGIC.indices) {
            require(raw[index] == MAGIC[index]) { "decrypt failed: bad seed or tampered payload" }
        }
        return raw.copyOfRange(MAGIC.size, raw.size).decodeToString()
    }

    private fun decodeBase64Url(token: String): ByteArray {
        val replaced = token.replace('-', '+').replace('_', '/')
        val remainder = replaced.length % 4
        val padded =
            if (remainder == 0) replaced else replaced + "=".repeat(4 - remainder)
        return Base64.getDecoder().decode(padded)
    }

    private class State(val words: IntArray, val present: BooleanArray, var acc: Int)

    private fun keystream(seed: String, mediaId: Int, length: Int): ByteArray {
        val state = initialState(seed, mediaId)
        val out = ByteArray(length)
        var offset = 0
        var counter = 0
        while (offset < length) {
            val word = nextWord(state, counter++)
            out[offset++] = (word and 0xFF).toByte()
            if (offset < length) out[offset++] = ((word ushr 8) and 0xFF).toByte()
            if (offset < length) out[offset++] = ((word ushr 16) and 0xFF).toByte()
            if (offset < length) out[offset++] = ((word ushr 24) and 0xFF).toByte()
        }
        return out
    }

    private fun initialState(seed: String, mediaId: Int): State {
        if (capitalI(seed.length)) {
            return State(
                words = rc4State(seed),
                present = BooleanArray(256) { true },
                acc = seedAcc(seed)
            )
        }
        val words = IntArray(61)
        val present = BooleanArray(61)
        var s = m(fnvSeed(seed) xor m(mediaId xor GOLDEN))
        for (index in 0 until 8) {
            if (c(index)) {
                val slot = (u32(s) % 61).toInt()
                s = rotl(s + GOLDEN, 7 + (7 and index))
                words[slot] = s xor m(s)
                present[slot] = true
                s = m(s + slot)
            } else {
                words[index] = MIX[15 and index]
                present[index] = true
            }
        }
        return State(words, present, m(ACC_SEED xor s))
    }

    private fun rc4State(seed: String): IntArray {
        val words = IntArray(256) { it }
        var a = 0
        for (index in 0 until 256) {
            a = (a + words[index] + seed[index % seed.length].code) and 255
            val swap = words[index]
            words[index] = words[a]
            words[a] = swap
        }
        return words
    }

    private fun seedAcc(seed: String): Int {
        var acc = 1732584193
        for (index in seed.indices) {
            acc = rotl(acc xor (seed[index].code * MIX[15 and index]), 5)
        }
        return m(acc)
    }

    private fun fnvSeed(seed: String): Int {
        var hash = FNV_OFFSET
        for (ch in seed) {
            hash = (hash xor ch.code) * 16777619
        }
        return m(hash)
    }

    private fun nextWord(state: State, counter: Int): Int {
        val words = state.words
        val acc = state.acc
        val slot = (u32(acc) % 61).toInt()
        val present = state.present[slot]
        val i = words[slot]
        val s = i xor (GOLDEN * (counter + 1))
        val mixed = (acc xor s) or (if (present) acc and s else 0)
        val left = rotl(mixed + acc, slot and 31)
        val right = rotl(acc, (slot * 7) and 31)
        val next = m((left xor right) + GOLDEN)
        words[slot] = next
        state.present[slot] = true
        state.acc = next
        return next
    }

    private fun c(value: Int): Boolean = ((value * (value + 1)) and 1) == 0

    private fun capitalI(value: Int): Boolean = ((value * (value + 1)) and 1) == 1

    private fun m(value: Int): Int {
        var x = value xor (value ushr 16)
        x *= 2246822507L.toInt()
        x = x xor (x ushr 13)
        x *= 3266489909L.toInt()
        x = x xor (x ushr 16)
        return x
    }

    private fun rotl(value: Int, bits: Int): Int {
        val shift = bits and 31
        return if (shift == 0) value else (value shl shift) or (value ushr (32 - shift))
    }

    private fun u32(value: Int): Long = value.toLong() and 0xFFFF_FFFFL
}

private fun providerWithServer(label: String, server: String): String =
    if (label.isBlank()) server else "$label · $server"

private const val FLAG_US = "🇺🇸"
private const val FLAG_DE = "🇩🇪"
private const val FLAG_FR = "🇫🇷"
private const val FLAG_IN = "🇮🇳"
private const val FLAG_MX = "🇲🇽"
private const val VIDY_SERVER_CONCURRENCY = 4
