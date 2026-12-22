package cx.miruro.app.data.subtitles

import cx.miruro.app.data.Http
import cx.miruro.app.data.Subtitle
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Side-loaded subtitles from OpenSubtitles' public Stremio addon. It needs no key, takes the IMDb
 * id the catalogue already carries, and answers with plain .srt URLs.
 */
object OpenSubtitles {

    private val client =
        OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /**
     * Every language the addon has for this title, one ranked release per language, with the
     * preferred language (or English) first and marked default. An unreachable addon yields an
     * empty list: subtitles are a bonus, never a reason to fail playback.
     */
    suspend fun search(
        imdbId: String,
        season: Int?,
        episode: Int?,
        preferredLanguage: String = SubtitleLanguages.preferred()
    ): List<Subtitle> = withContext(Dispatchers.IO) {
        val request =
            Request.Builder()
                .url(searchUrl(imdbId, season, episode))
                .header("User-Agent", Http.UA)
                .build()

        val payload =
            runCatching {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    response.body.string()
                }
            }
                .getOrNull() ?: return@withContext emptyList()

        rankSubtitles(payload, season, episode, preferredLanguage)
    }

    internal fun searchUrl(imdbId: String, season: Int?, episode: Int?): String {
        val path =
            if (season != null && episode != null) {
                "series/$imdbId:$season:$episode"
            } else {
                "movie/$imdbId"
            }
        return "$BASE/subtitles/$path.json"
    }

    /**
     * Parses the addon payload and keeps the best release per language. Invalid extensions,
     * hearing-impaired and split releases, and wrong episodes are rejected before scoring.
     */
    internal fun rankSubtitles(
        payload: String,
        season: Int?,
        episode: Int?,
        preferredLanguage: String = SubtitleLanguages.preferred()
    ): List<Subtitle> {
        val root =
            runCatching { json.parseToJsonElement(payload) }
                .getOrNull() as? JsonObject ?: return emptyList()
        val entries = root["subtitles"] as? JsonArray ?: return emptyList()

        val candidates = ArrayList<Candidate>()
        entries.forEachIndexed { index, element ->
            val entry =
                runCatching {
                    json.decodeFromJsonElement(Entry.serializer(), element)
                }
                    .getOrNull() ?: return@forEachIndexed
            candidate(entry, index, season, episode)?.let(candidates::add)
        }

        // No target frame rate exists to score fpsMilli against, so addon order is the stable
        // final tie-breaker after episode completeness and encoding quality.
        val sorted =
            candidates.sortedWith(
                compareBy<Candidate> { it.episodeRank }
                    .thenBy { it.encodingRank }
                    .thenBy { it.order }
            )

        val byLanguage = LinkedHashMap<String, MutableList<Candidate>>()
        for (candidate in sorted) {
            byLanguage.getOrPut(candidate.language) { mutableListOf() }.add(candidate)
        }

        val picked = ArrayList<Candidate>()
        val usedUrls = HashSet<String>()
        for (candidatesForLanguage in byLanguage.values) {
            for (candidate in candidatesForLanguage) {
                if (usedUrls.add(candidate.url)) {
                    picked.add(candidate)
                    break
                }
            }
        }

        val defaultLanguage =
            SubtitleLanguages.chooseLanguage(
                picked.map { it.language },
                preferredLanguage
            )
        val ordered = ArrayList<Candidate>(picked.size)
        if (defaultLanguage != null) {
            picked.firstOrNull { it.language == defaultLanguage }?.let(ordered::add)
        }
        picked.forEach { candidate ->
            if (candidate.language != defaultLanguage) ordered.add(candidate)
        }

        return ordered.take(MAX_TRACKS).map { candidate ->
            Subtitle(
                language = candidate.language,
                label = SubtitleLanguages.cleanLabel(candidate.language, null),
                file = candidate.url,
                format = "srt",
                isDefault = candidate.language == defaultLanguage
            )
        }
    }

    private fun candidate(entry: Entry, order: Int, season: Int?, episode: Int?): Candidate? {
        val url = entry.url.trim()
        val http = url.startsWith("https://", true) || url.startsWith("http://", true)
        if (url.isEmpty() || !http) return null
        val fileName = entry.fileName.trim()
        if (!fileName.endsWith(".srt", ignoreCase = true)) return null
        val rawLanguage = entry.lang.trim().lowercase().replace('_', '-')
        if (!LANGUAGE_CODE.matches(rawLanguage)) return null
        val language = SubtitleLanguages.normalize(rawLanguage) ?: return null
        val episodeRank = episodeRank(entry, season, episode) ?: return null
        if (rejectedRelease(entry)) return null

        return Candidate(
            url = url,
            language = language,
            episodeRank = episodeRank,
            encodingRank = subtitleEncodingRank(entry.subEncoding),
            order = order
        )
    }

    private fun episodeRank(entry: Entry, season: Int?, episode: Int?): Int? {
        if (season != null && episode != null) {
            if (entry.season != null && entry.season != season) return null
            if (entry.episode != null && entry.episode != episode) return null
            return if (entry.season == season && entry.episode == episode) 0 else 1
        }
        val seasonOk = entry.season == null || entry.season == 0
        val episodeOk = entry.episode == null || entry.episode == 0
        return if (seasonOk && episodeOk) 0 else 1
    }

    private fun rejectedRelease(entry: Entry): Boolean = listOf(
        entry.fileName,
        entry.movieReleaseName,
        entry.releaseGroup,
        entry.releaseFormat,
        entry.releaseOther
    )
        .any { containsHearingImpairedMarker(it) || containsSplitReleaseMarker(it) }

    private data class Candidate(
        val url: String,
        val language: String,
        val episodeRank: Int,
        val encodingRank: Int,
        val order: Int
    )

    @Serializable
    private data class Entry(
        val id: String = "",
        val url: String = "",
        @SerialName("SubEncoding") val subEncoding: String = "",
        val lang: String = "",
        val m: String = "",
        val g: String = "",
        @SerialName("subtitleFileName") val fileName: String = "",
        @SerialName("movieReleaseName") val movieReleaseName: String = "",
        val releaseGroup: String = "",
        val releaseFormat: String = "",
        val releaseOther: String = "",
        val fpsMilli: Int? = null,
        val season: Int? = null,
        val episode: Int? = null
    )

    private val LANGUAGE_CODE = Regex("^[a-z]{2,3}(-[a-z0-9]+)*$")
    private const val BASE = "https://opensubtitles-v3.strem.io"
    private const val TIMEOUT_SECONDS = 12L
    internal const val MAX_TRACKS = 40
}

private val TOKEN_SPLIT = Regex("[^a-z0-9]+")
private val NUMBERED_SPLIT = Regex("^(cd|disc)\\d+$")

private fun tokens(text: String): List<String> =
    text.lowercase().split(TOKEN_SPLIT).filter { it.isNotEmpty() }

/** Detects HI/SDH markers and "hearing impaired" releases without matching words like Chicago. */
internal fun containsHearingImpairedMarker(text: String): Boolean {
    val words = tokens(text)
    for (index in words.indices) {
        val token = words[index]
        if (token == "hearing" && words.getOrNull(index + 1) == "impaired") return true
        if (token == "hearingimpaired") return true
        if (token == "hi" || token == "sdh") {
            val previous = words.getOrNull(index - 1)
            val next = words.getOrNull(index + 1)
            val negated =
                previous in setOf("no", "non", "without") ||
                    next in setOf("removed", "stripped", "free")
            if (!negated) return true
        }
    }
    return false
}

/** Rejects CD1/CD2/Disc1/Disc2 style split releases, including "Disc 2" spaced variants. */
internal fun containsSplitReleaseMarker(text: String): Boolean {
    val words = tokens(text)
    for (index in words.indices) {
        val token = words[index]
        if (NUMBERED_SPLIT.matches(token)) return true
        val next = words.getOrNull(index + 1)
        if ((token == "cd" || token == "disc") && next != null && next.all { it.isDigit() }) {
            return true
        }
    }
    return false
}

/** UTF-8 and ASCII are preferred over legacy code pages and unknown encodings. */
internal fun subtitleEncodingRank(raw: String): Int {
    val encoding = raw.trim().lowercase()
    return when {
        encoding.isEmpty() || encoding == "0" || encoding == "unknown" -> 2

        encoding == "utf-8" ||
            encoding == "utf8" ||
            encoding == "ascii" ||
            encoding == "us-ascii" -> 0

        else -> 1
    }
}
