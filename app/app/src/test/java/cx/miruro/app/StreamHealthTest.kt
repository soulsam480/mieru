package cx.miruro.app

import cx.miruro.app.data.embed.StreamHealthCheck
import cx.miruro.app.data.embed.healthyResponse
import cx.miruro.app.data.embed.isDashLike
import cx.miruro.app.data.embed.isDashManifestBody
import cx.miruro.app.data.embed.isHlsLike
import org.junit.Assert.assertEquals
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
                hlsLike = true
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
                hlsLike = true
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
                hlsLike = true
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
                hlsLike = false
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
                hlsLike = false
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
                hlsLike = true
            )
        )
    }

    @Test
    fun a_master_hls_url_with_an_html_body_is_dead() {
        assertTrue(isHlsLike("https://cdn.example/master/hls"))
        assertFalse(
            healthyResponse(
                code = 200,
                contentType = "text/html",
                prefix = "<!doctype html>blocked",
                hlsLike = isHlsLike("https://cdn.example/master/hls")
            )
        )
    }

    @Test
    fun a_valid_dash_manifest_is_healthy_and_query_strings_are_ignored() {
        val mpd =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static">
              <Period/>
            </MPD>
            """
                .trimIndent()
        val url = "https://surge.example/sacdn/index.mpd?host=abc&sc=1"

        assertTrue(isDashLike(url))
        assertTrue(isDashLike("https://cdn.example/INDEX.MPD#frag"))
        assertFalse(isDashLike("https://cdn.example/index.m3u8?next=.mpd"))
        assertTrue(isDashManifestBody(mpd))
        assertTrue(isDashManifestBody("\uFEFF  <?xml version=\"1.0\"?><MPD></MPD>"))
        assertTrue(
            healthyResponse(
                code = 200,
                contentType = "application/dash+xml",
                prefix = mpd,
                hlsLike = false,
                dashLike = isDashLike(url)
            )
        )
        assertTrue(
            healthyResponse(
                code = 206,
                contentType = null,
                prefix = mpd,
                hlsLike = false,
                dashLike = isDashLike(url)
            )
        )
        assertTrue(
            healthyResponse(
                code = 200,
                contentType = "application/dash+xml",
                prefix = mpd,
                hlsLike = false,
                dashLike = false
            )
        )
    }

    @Test
    fun dash_urls_with_html_403_or_json_bodies_are_dead() {
        assertFalse(
            healthyResponse(
                code = 200,
                contentType = "text/html",
                prefix = "<!doctype html><html>blocked</html>",
                hlsLike = false,
                dashLike = true
            )
        )
        assertFalse(
            healthyResponse(
                code = 403,
                contentType = "application/dash+xml",
                prefix = "<MPD></MPD>",
                hlsLike = false,
                dashLike = true
            )
        )
        assertFalse(
            healthyResponse(
                code = 200,
                contentType = "application/dash+xml",
                prefix = "<html>blocked</html>",
                hlsLike = false,
                dashLike = false
            )
        )
        assertFalse(
            healthyResponse(
                code = 200,
                contentType = "application/json",
                prefix = """[{"resolution":"1080p","url":"https://x.example/1080.m3u8"}]""",
                hlsLike = false,
                dashLike = true
            )
        )
    }

    @Test
    fun health_request_carries_captured_playlist_headers() {
        val request =
            StreamHealthCheck()
                .request(
                    url = "https://cdn.example/index.mpd?host=a&sc=b",
                    headers =
                        mapOf(
                            "Referer" to "https://vidlink.pro/",
                            "Origin" to "https://vidlink.pro",
                            "Cookie" to "sid=1"
                        ),
                    rangeBytes = 16
                )

        assertEquals("https://vidlink.pro/", request.header("Referer"))
        assertEquals("https://vidlink.pro", request.header("Origin"))
        assertEquals("sid=1", request.header("Cookie"))
        assertEquals("bytes=0-15", request.header("Range"))
    }
}
