package cx.miruro.app

import cx.miruro.app.data.embed.healthyResponse
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The health decision, without a network: a dead host is a 403, a CDN error page is a fake 200. */
class StreamHealthTest {

    @Test
    fun a_2xx_playlist_is_healthy() {
        assertTrue(
            healthyResponse(
                code = 200,
                contentType = "application/vnd.apple.mpegurl",
                prefix = "#EXTM3U\n#EXT-X-VERSION:3",
                hlsUrl = true
            )
        )
    }

    @Test
    fun a_403_is_dead() {
        assertFalse(
            healthyResponse(
                code = 403,
                contentType = null,
                prefix = "",
                hlsUrl = true
            )
        )
    }

    @Test
    fun an_html_error_page_on_an_m3u8_url_is_dead() {
        assertFalse(
            healthyResponse(
                code = 200,
                contentType = "text/html",
                prefix = "<!doctype html><html>blocked</html>",
                hlsUrl = true
            )
        )
    }

    @Test
    fun a_content_type_that_says_m3u8_still_needs_the_playlist_header() {
        assertFalse(
            healthyResponse(
                code = 200,
                contentType = "application/vnd.apple.mpegurl",
                prefix = "not a playlist",
                hlsUrl = false
            )
        )
    }

    @Test
    fun a_partial_mp4_is_healthy() {
        assertTrue(
            healthyResponse(
                code = 206,
                contentType = "video/mp4",
                prefix = "ftypisom",
                hlsUrl = false
            )
        )
    }

    @Test
    fun a_bom_before_the_playlist_header_is_tolerated() {
        assertTrue(
            healthyResponse(
                code = 200,
                contentType = null,
                prefix = "\uFEFF  #EXTM3U",
                hlsUrl = true
            )
        )
    }
}
