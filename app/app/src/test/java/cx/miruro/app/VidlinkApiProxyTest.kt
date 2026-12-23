package cx.miruro.app

import cx.miruro.app.data.embed.OkHttpVidlinkApiFetcher
import cx.miruro.app.data.embed.VIDLINK_PLAYBACK_ENVIRONMENT_HEADER
import cx.miruro.app.data.embed.VIDLINK_PROXY_TIMEOUT_MS
import cx.miruro.app.data.embed.VidlinkApiFetcher
import cx.miruro.app.data.embed.VidlinkApiProxy
import cx.miruro.app.data.embed.VidlinkProxyBody
import cx.miruro.app.data.embed.isVidlinkApiUrl
import cx.miruro.app.data.embed.proxyContentType
import cx.miruro.app.data.embed.readBoundedBytes
import cx.miruro.app.data.embed.validateVidlinkApiResponse
import cx.miruro.app.data.embed.vidlinkApiHeaders
import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The narrow vidlink playback-API proxy: URL match, header rewrite and response validation. */
class VidlinkApiProxyTest {

    private val apiUrl = "https://vidlink.pro/api/b/movie/155?multiLang=0"
    private val tvUrl = "https://vidlink.pro/api/b/tv/73375/2/1?multiLang=0"
    private val pageUrl =
        "https://vidlink.pro/movie/155?primaryColor=0278fd&player=jw&autoplay=true"
    private val validJson =
        """{"stream":{"type":"dash-hevc","url":"https://surge.example/index.mpd?host=a&sc=b"}}"""

    private fun response(
        status: Int = 200,
        contentType: String? = "application/json; charset=utf-8",
        body: String = validJson,
        headers: Map<String, String> =
            mapOf(
                "Content-Type" to "application/json; charset=utf-8",
                "Content-Length" to "${validJson.length}",
                "Content-Encoding" to "gzip",
                "Transfer-Encoding" to "chunked",
                "Set-Cookie" to "sid=abc"
            )
    ) = VidlinkProxyBody(status, contentType, headers, body.toByteArray())

    private fun proxy(
        fetch: (String, Map<String, String>, Int) -> VidlinkProxyBody?,
        maxBytes: Int = 512 * 1024
    ) = VidlinkApiProxy(
        VidlinkApiFetcher { url, headers, cap ->
            fetch(url, headers, cap)
        },
        maxBytes
    )

    @Test
    fun only_vidlink_playback_api_urls_match() {
        assertTrue(isVidlinkApiUrl(apiUrl))
        assertTrue(isVidlinkApiUrl(tvUrl))
        assertTrue(isVidlinkApiUrl("https://vidlink.pro/api/b/movie/155"))
        assertFalse(isVidlinkApiUrl("https://www.vidlink.pro/api/b/movie/155"))
        assertFalse(isVidlinkApiUrl("http://vidlink.pro/api/b/movie/155"))
        assertFalse(isVidlinkApiUrl("https://vidlink.pro/api/b"))
        assertFalse(isVidlinkApiUrl("https://vidlink.pro/api/other/movie/155"))
        assertFalse(isVidlinkApiUrl("https://vidlink.pro.evil.example/api/b/movie/155"))
        assertFalse(isVidlinkApiUrl("https://evil.example/api/b/movie/155"))
        assertFalse(isVidlinkApiUrl("not a url"))
    }

    @Test
    fun headers_force_dash_environment_and_preserve_page_data() {
        val requestHeaders =
            mapOf(
                "x-playback-environment" to "hls",
                "X-Other" to "keep",
                "Referer" to pageUrl,
                "Origin" to "https://vidlink.pro",
                "User-Agent" to "PageUA/1",
                "Cookie" to "raw=1",
                "Authorization" to "Bearer token",
                "Accept" to "application/json",
                "Accept-Encoding" to "gzip",
                "Range" to "bytes=0-",
                "Sec-Fetch-Site" to "same-origin",
                "Host" to "vidlink.pro"
            )

        val headers = vidlinkApiHeaders(apiUrl, requestHeaders, "jar=1", pageUrl, "Fallback/1")

        assertEquals("dash-hevc", headers[VIDLINK_PLAYBACK_ENVIRONMENT_HEADER])
        assertEquals(
            "the environment header must appear once",
            1,
            headers.keys.count { it.equals(VIDLINK_PLAYBACK_ENVIRONMENT_HEADER, ignoreCase = true) }
        )
        assertEquals(pageUrl, headers["Referer"])
        assertEquals("https://vidlink.pro", headers["Origin"])
        assertEquals("PageUA/1", headers["User-Agent"])
        assertEquals("Bearer token", headers["Authorization"])
        assertEquals("application/json", headers["Accept"])
        assertEquals("keep", headers["X-Other"])
        assertEquals("jar=1", headers["Cookie"])
        assertNull(headers["Accept-Encoding"])
        assertNull(headers["Range"])
        assertNull(headers["Sec-Fetch-Site"])
        assertNull(headers["Host"])
    }

    @Test
    fun fallback_origin_referer_user_agent_and_cookie_are_added_when_missing() {
        val headers = vidlinkApiHeaders(apiUrl, emptyMap(), null, pageUrl, "Fallback/1")

        assertEquals("dash-hevc", headers[VIDLINK_PLAYBACK_ENVIRONMENT_HEADER])
        assertEquals("https://vidlink.pro", headers["Origin"])
        assertEquals(pageUrl, headers["Referer"])
        assertEquals("Fallback/1", headers["User-Agent"])
        assertNull(headers["Cookie"])

        val requestCookie =
            vidlinkApiHeaders(apiUrl, mapOf("Cookie" to "raw=1"), "  ", pageUrl, "Fallback/1")
        assertEquals("raw=1", requestCookie["Cookie"])
    }

    @Test
    fun valid_response_is_forwarded_with_filtered_headers() {
        var seenUrl = ""
        var seenHeaders: Map<String, String> = emptyMap()
        var seenCap = -1
        val proxy =
            proxy(
                fetch = { url, headers, cap ->
                    seenUrl = url
                    seenHeaders = headers
                    seenCap = cap
                    response()
                },
                maxBytes = 4096
            )

        val attempt =
            proxy.intercept(
                url = apiUrl,
                requestHeaders = mapOf("Referer" to pageUrl, "x-playback-environment" to "hls"),
                cookie = "jar=1",
                fallbackReferer = pageUrl,
                fallbackUserAgent = "Fallback/1"
            )

        assertEquals(apiUrl, seenUrl)
        assertEquals(4096, seenCap)
        assertEquals("dash-hevc", seenHeaders[VIDLINK_PLAYBACK_ENVIRONMENT_HEADER])
        assertEquals("jar=1", seenHeaders["Cookie"])
        val body = attempt.body
        assertEquals("ok", attempt.reason)
        assertEquals(200, attempt.statusCode)
        assertNotNull(body)
        assertArrayEquals(validJson.toByteArray(), body!!.body)
        assertEquals("application/json; charset=utf-8", body.contentType)
        assertTrue(body.headers.containsKey("Content-Type"))
        assertTrue(body.headers.containsKey("Set-Cookie"))
        assertNull(body.headers["Content-Length"])
        assertNull(body.headers["Content-Encoding"])
        assertNull(body.headers["Transfer-Encoding"])
    }

    @Test
    fun non_matching_urls_never_call_the_fetcher() {
        var calls = 0
        val proxy = proxy({ _, _, _ ->
            calls += 1
            response()
        })

        val attempt =
            proxy.intercept(
                url = "https://vidlink.pro/api/other/movie/155",
                requestHeaders = emptyMap(),
                cookie = null,
                fallbackReferer = pageUrl
            )

        assertNull(attempt.body)
        assertNull(attempt.statusCode)
        assertEquals("not-vidlink-api", attempt.reason)
        assertEquals(0, calls)
    }

    @Test
    fun non_2xx_and_transport_failures_fall_through() {
        val forbidden = proxy({ _, _, _ -> response(status = 403) })
        val denied =
            forbidden.intercept(apiUrl, emptyMap(), null, pageUrl, "Fallback/1")
        assertNull(denied.body)
        assertEquals(403, denied.statusCode)
        assertEquals("http-403", denied.reason)

        val throwing =
            proxy({ _, _, _ -> error("socket timeout") })
        val thrown =
            throwing.intercept(apiUrl, emptyMap(), null, pageUrl, "Fallback/1")
        assertNull(thrown.body)
        assertNull(thrown.statusCode)
        assertEquals("fetch-failed", thrown.reason)

        val empty = proxy({ _, _, _ -> null })
        val missing = empty.intercept(apiUrl, emptyMap(), null, pageUrl, "Fallback/1")
        assertNull(missing.body)
        assertEquals("fetch-failed", missing.reason)
    }

    @Test
    fun empty_non_json_and_oversized_bodies_are_rejected() {
        assertEquals(
            "empty",
            validateVidlinkApiResponse(200, "application/json", emptyMap(), ByteArray(0)).reason
        )
        assertEquals(
            "non-json",
            validateVidlinkApiResponse(
                200,
                "text/html",
                emptyMap(),
                "<html>blocked</html>".toByteArray()
            )
                .reason
        )
        assertEquals(
            "non-json",
            validateVidlinkApiResponse(
                200,
                "application/json",
                emptyMap(),
                "[{broken".toByteArray()
            )
                .reason
        )
        val largeJson = """{"stream":{"url":"https://cdn.example/${"a".repeat(200)}.mpd"}}"""
        assertEquals(
            "oversized",
            validateVidlinkApiResponse(
                200,
                "application/json",
                emptyMap(),
                largeJson.toByteArray(),
                maxBytes = 32
            )
                .reason
        )

        val proxy = proxy({ _, _, _ -> response(body = "<html>blocked</html>") })
        assertNull(proxy.intercept(apiUrl, emptyMap(), null, pageUrl, "Fallback/1").body)
    }

    @Test
    fun missing_content_type_defaults_to_json_and_utf8() {
        assertEquals("application/json" to "utf-8", proxyContentType(null))
        assertEquals("application/json" to "utf-8", proxyContentType(""))
        assertEquals("application/json" to "utf-8", proxyContentType("application/json"))
        assertEquals(
            "application/json" to "utf-8",
            proxyContentType("application/json; charset=UTF-8")
        )
        assertEquals("text/plain" to "utf-8", proxyContentType("text/plain"))
        assertTrue(
            validateVidlinkApiResponse(
                200,
                null,
                emptyMap(),
                validJson.toByteArray()
            )
                .body != null
        )
    }

    @Test
    fun bounded_read_stops_at_the_cap() {
        assertEquals(5, readBoundedBytes(ByteArrayInputStream(ByteArray(20)), 5).size)
        assertEquals(0, readBoundedBytes(ByteArrayInputStream(ByteArray(5)), 0).size)
        assertEquals(20, readBoundedBytes(ByteArrayInputStream(ByteArray(20)), 50).size)
        assertEquals(5, readBoundedBytes(ByteArrayInputStream(ByteArray(5)), 50).size)
    }

    @Test
    fun default_fetcher_client_is_time_bounded() {
        val client = OkHttpVidlinkApiFetcher.defaultClient()
        val timeout = VIDLINK_PROXY_TIMEOUT_MS.toInt()

        assertEquals(timeout, client.connectTimeoutMillis)
        assertEquals(timeout, client.readTimeoutMillis)
        assertEquals(timeout, client.callTimeoutMillis)
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
    }
}
