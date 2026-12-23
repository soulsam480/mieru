package cx.miruro.app

import cx.miruro.app.data.embed.EmbedHostProfiles
import cx.miruro.app.data.embed.PROVIDER_SESSION_TIMEOUT_MS
import cx.miruro.app.data.embed.extractPlaylistHeaders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Host wait budgets, queue sizing and captured playlist request-header policy. */
class EmbedHostPolicyTest {

    private companion object {
        const val INSPECTION_RESERVE_MS = 15_000L
    }

    private val viduki4 = "https://www.viduki.net/4/movie/155?color=0278fd"
    private val viduki1 = "https://www.viduki.net/1/movie/155?color=0278fd"
    private val viduki2 = "https://www.viduki.net/2/tv/73375/2/1?color=0278fd"
    private val vidlink =
        "https://vidlink.pro/movie/155?primaryColor=0278fd&player=jw&autoplay=true"
    private val vidfast =
        "https://vidfast.pro/movie/155?autoPlay=true&title=true&poster=true&theme=0278fd"

    @Test
    fun host_profiles_match_provider_pages_ignoring_query_strings() {
        assertEquals("viduki-premium", EmbedHostProfiles.forUrl(viduki4).name)
        assertEquals("viduki-main", EmbedHostProfiles.forUrl(viduki1).name)
        assertEquals("viduki-multilang", EmbedHostProfiles.forUrl(viduki2).name)
        assertEquals("vidlink", EmbedHostProfiles.forUrl(vidlink).name)
        assertEquals("vidfast", EmbedHostProfiles.forUrl(vidfast).name)
        assertEquals(
            "vidfast",
            EmbedHostProfiles.forUrl("https://vidfast.vc/tv/1/1/1?autoPlay=true").name
        )
        assertEquals(
            "default",
            EmbedHostProfiles.forUrl("https://www.viduki.net/40/movie/155").name
        )
        assertEquals(
            "default",
            EmbedHostProfiles.forUrl("https://unknown.example/embed/movie/155").name
        )
    }

    @Test
    fun no_select_pages_get_a_full_window_and_the_premium_select_waits_for_options() {
        val main = EmbedHostProfiles.forUrl(viduki1)
        val multilang = EmbedHostProfiles.forUrl(viduki2)
        val link = EmbedHostProfiles.forUrl(vidlink)
        val fast = EmbedHostProfiles.forUrl(vidfast)
        val premium = EmbedHostProfiles.forUrl(viduki4)

        assertTrue("viduki /1 budget too short", main.timeoutMs > 3_000L)
        assertTrue("viduki /1 must outlast the 15s cap", main.timeoutMs > 15_000L)
        assertTrue("viduki /2 must cover a slow PoW chain", multilang.timeoutMs >= 35_000L)
        assertEquals("viduki /2 should match /1", main.timeoutMs, multilang.timeoutMs)
        assertTrue("vidlink page load needs room", link.timeoutMs >= 25_000L)
        assertTrue("vidfast autoplay needs room", fast.timeoutMs >= 20_000L)
        assertTrue("premium select detection must wait", premium.selectDetectWaitMs >= 30_000L)
        assertTrue("premium select options must wait", premium.selectOptionsWaitMs >= 30_000L)
        assertTrue("premium option wait too short", premium.optionWaitMs >= 4_000L)
        assertTrue("premium budget too short", premium.timeoutMs >= 90_000L)
        assertTrue(premium.maxServerOptions >= 10)
        assertTrue("premium frame diagnostics must be enabled", premium.diagnoseFrames)
        assertFalse("other profiles must not log subframes", main.diagnoseFrames)
        assertFalse("other profiles must not log subframes", multilang.diagnoseFrames)
        assertFalse("other profiles must not log subframes", link.diagnoseFrames)
        assertFalse("other profiles must not log subframes", fast.diagnoseFrames)
        assertTrue(
            "premium timeout must cover option waiting plus full enumeration",
            premium.selectOptionsWaitMs + premium.maxServerOptions * premium.optionWaitMs <=
                premium.timeoutMs
        )
    }

    @Test
    fun an_explicit_timeout_overrides_the_host_budget_and_queue_fits_the_provider_cap() {
        val profile = EmbedHostProfiles.premiumEmbeds
        assertEquals(profile.timeoutMs, EmbedHostProfiles.timeoutFor(profile, null))
        assertEquals(2_000L, EmbedHostProfiles.timeoutFor(profile, 2_000L))

        val permits = EmbedHostProfiles.WEB_VIEW_PERMITS
        assertTrue("three WebViews must be allowed at once", permits >= 3)
        val webTimeouts =
            listOf(
                EmbedHostProfiles.premiumEmbeds.timeoutMs,
                EmbedHostProfiles.vidukiMain.timeoutMs,
                EmbedHostProfiles.multiLanguage.timeoutMs,
                EmbedHostProfiles.vidlink.timeoutMs,
                EmbedHostProfiles.vidfast.timeoutMs
            )
                .sortedDescending()
        val webBound = listScheduleBound(webTimeouts, permits)
        assertTrue(
            "five WebView providers could exceed the session provider budget: ${webBound}ms",
            webBound + INSPECTION_RESERVE_MS < PROVIDER_SESSION_TIMEOUT_MS
        )

        // Direct providers that fail fall back to the same WebView pool with the default profile.
        val allTimeouts = webTimeouts + List(3) { EmbedHostProfiles.default.timeoutMs }
        val allBound = listScheduleBound(allTimeouts.sortedDescending(), permits)
        assertTrue(
            "direct fallbacks could push a queued provider past the session timeout: ${allBound}ms",
            allBound + INSPECTION_RESERVE_MS < PROVIDER_SESSION_TIMEOUT_MS
        )
    }

    /** Classic list-scheduling bound: sum/m + (1 - 1/m) * max. */
    private fun listScheduleBound(timeouts: List<Long>, permits: Int): Double =
        timeouts.sum().toDouble() / permits +
            (permits - 1) * timeouts.first().toDouble() / permits

    @Test
    fun captured_playlist_headers_keep_cdn_headers_and_drop_volatile_browser_ones() {
        val headers =
            mapOf(
                "Referer" to "https://vidlink.pro/",
                "origin" to "https://vidlink.pro",
                "User-Agent" to "MieruTest/1.0",
                "Cookie" to "raw=old",
                "X-Playback-Token" to "abc",
                "Accept-Encoding" to "gzip",
                "Range" to "bytes=0-",
                "Sec-Fetch-Site" to "cross-site",
                "Connection" to "keep-alive",
                "Authorization" to "Bearer token"
            )

        val extracted = extractPlaylistHeaders(headers, cookie = "jar=1")

        assertEquals("https://vidlink.pro/", extracted["Referer"])
        assertEquals("https://vidlink.pro", extracted["origin"])
        assertEquals("MieruTest/1.0", extracted["User-Agent"])
        assertEquals("abc", extracted["X-Playback-Token"])
        assertEquals("Bearer token", extracted["Authorization"])
        assertEquals("jar=1", extracted["Cookie"])
        assertNull(extracted["Accept-Encoding"])
        assertNull(extracted["Range"])
        assertNull(extracted["Sec-Fetch-Site"])
        assertNull(extracted["Connection"])

        val missingJar =
            extractPlaylistHeaders(mapOf("Cookie" to "raw=old"), cookie = null)
        assertEquals("raw=old", missingJar["Cookie"])
        val blankJar =
            extractPlaylistHeaders(mapOf("Cookie" to "raw=old"), cookie = "   ")
        assertEquals("raw=old", blankJar["Cookie"])
        assertTrue(extractPlaylistHeaders(emptyMap(), null).isEmpty())
    }

    @Test
    fun blank_header_values_are_ignored() {
        val extracted =
            extractPlaylistHeaders(
                mapOf("Referer" to " ", "Origin" to "https://embed.example"),
                null
            )

        assertEquals(mapOf("Origin" to "https://embed.example"), extracted)
        assertFalse(extracted.containsKey("Referer"))
    }
}
