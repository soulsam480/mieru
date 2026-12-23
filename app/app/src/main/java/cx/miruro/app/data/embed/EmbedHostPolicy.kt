package cx.miruro.app.data.embed

import java.net.URI

/**
 * Timing budget and DOM expectations for one embed host family. Pages that run their own
 * proof-of-work bootstrap need much longer than a page that just hands back a playlist, and a
 * page with a server `<select>` needs extra time for its options to fill before enumeration.
 */
internal data class EmbedHostProfile(
    val name: String,
    /** Hard cap on one page window, measured after a WebView permit is acquired. */
    val timeoutMs: Long,
    /** How long a missing server select keeps being probed. */
    val selectDetectWaitMs: Long = DEFAULT_SELECT_DETECT_WAIT_MS,
    /** How long a found but empty server select may take to fill its options. */
    val selectOptionsWaitMs: Long = DEFAULT_SELECT_OPTIONS_WAIT_MS,
    /** How long one selected server option may take to request its playlist. */
    val optionWaitMs: Long = DEFAULT_OPTION_WAIT_MS,
    val maxServerOptions: Int = DEFAULT_MAX_SERVER_OPTIONS,
    /** Emit bounded subframe/option diagnostics for this host (viduki /4). */
    val diagnoseFrames: Boolean = false
) {
    private companion object {
        const val DEFAULT_SELECT_DETECT_WAIT_MS = 3_000L
        const val DEFAULT_SELECT_OPTIONS_WAIT_MS = 3_000L
        const val DEFAULT_OPTION_WAIT_MS = 1_500L
        const val DEFAULT_MAX_SERVER_OPTIONS = 12
    }
}

/**
 * Pure host matching and wait budgets for the hidden WebView resolver. Timeouts were sized from
 * measured page behavior: vidlink needs ~12s to load its Next.js player and WASM token generator,
 * viduki `/1` and `/2` run an Altcha PoW chain before their API call, and viduki `/4` runs the
 * same chain before filling its server select, then needs extra time per iframe player option.
 */
internal object EmbedHostProfiles {
    /**
     * Enough pages in flight to fit all three viduki providers concurrently while keeping the
     * worst-case queue inside the session provider timeout.
     */
    const val WEB_VIEW_PERMITS = 3

    val default =
        EmbedHostProfile(
            name = "default",
            timeoutMs = 20_000L
        )

    val vidukiMain =
        EmbedHostProfile(
            name = "viduki-main",
            timeoutMs = 35_000L
        )

    val multiLanguage =
        EmbedHostProfile(
            name = "viduki-multilang",
            timeoutMs = 35_000L
        )

    val premiumEmbeds =
        EmbedHostProfile(
            name = "viduki-premium",
            timeoutMs = 90_000L,
            selectDetectWaitMs = 35_000L,
            selectOptionsWaitMs = 35_000L,
            optionWaitMs = 4_000L,
            diagnoseFrames = true
        )

    val vidlink =
        EmbedHostProfile(
            name = "vidlink",
            timeoutMs = 30_000L
        )

    val vidfast =
        EmbedHostProfile(
            name = "vidfast",
            timeoutMs = 25_000L
        )

    fun forUrl(embedUrl: String): EmbedHostProfile {
        val uri = runCatching { URI(embedUrl.trim()) }.getOrNull()
        val host = uri?.host?.lowercase().orEmpty()
        val path = uri?.path.orEmpty()
        return when {
            hostMatches(host, "viduki.net") && under(path, "/4") -> premiumEmbeds
            hostMatches(host, "viduki.net") && under(path, "/2") -> multiLanguage
            hostMatches(host, "viduki.net") && under(path, "/1") -> vidukiMain
            hostMatches(host, "vidlink.pro") -> vidlink
            hostMatches(host, "vidfast.pro") || hostMatches(host, "vidfast.vc") -> vidfast
            else -> default
        }
    }

    /** An explicit caller timeout overrides the profile; null uses the host budget. */
    fun timeoutFor(profile: EmbedHostProfile, overrideMs: Long?): Long =
        overrideMs ?: profile.timeoutMs

    private fun hostMatches(host: String, domain: String): Boolean =
        host == domain || host.endsWith(".$domain")

    private fun under(path: String, prefix: String): Boolean =
        path == prefix || path.startsWith("$prefix/")
}

private val PLAYLIST_HEADER_NAMES =
    setOf("referer", "origin", "user-agent", "authorization", "cookie")

/**
 * Keeps only the headers a CDN or playlist server may require. Volatile browser headers such as
 * Range, Accept-Encoding and Sec-Fetch-* are dropped so health checks and ExoPlayer can fetch the
 * full manifest; custom X-* headers the page itself added are preserved. The cookie jar wins over
 * the request's Cookie value when both exist.
 */
internal fun extractPlaylistHeaders(
    requestHeaders: Map<String, String>,
    cookie: String?
): Map<String, String> = buildMap {
    var requestCookie: String? = null
    requestHeaders.forEach { (name, value) ->
        if (value.isBlank()) return@forEach
        val lower = name.lowercase()
        if (lower == "cookie") {
            requestCookie = value
            return@forEach
        }
        if (lower in PLAYLIST_HEADER_NAMES || lower.startsWith("x-")) {
            put(name, value)
        }
    }
    val effectiveCookie = cookie?.takeIf { it.isNotBlank() } ?: requestCookie
    if (effectiveCookie != null) put("Cookie", effectiveCookie)
}
