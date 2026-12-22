package cx.miruro.app

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import cx.miruro.app.data.Http
import cx.miruro.app.data.embed.MAX_PLAYLIST_BODY_BYTES
import cx.miruro.app.data.embed.PlaylistBodyFetcher
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.keepTopLevelPlaylists
import cx.miruro.app.data.embed.sanitizeCrossHostRedirect
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Playlist body fetching: headers, redirects, failures, timeout, size cap and final URL. */
class PlaylistBodyFetcherTest {

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private val executor = Executors.newCachedThreadPool()
    private val observedHeaders = Collections.synchronizedList(mutableListOf<Map<String, String>>())

    @Volatile private var portRedirectTarget: String = ""

    private val masterBody =
        """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
        720p/index.m3u8
        """
            .trimIndent()

    private val mediaBody = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\nseg.ts\n"

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("0.0.0.0", 0), 0)
        server.executor = executor
        server.createContext("/redirect/master.m3u8") { exchange ->
            recordHeaders(exchange)
            exchange.responseHeaders.add("Location", "/cdn/path/master.m3u8")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/redirect-cross.m3u8") { exchange ->
            recordHeaders(exchange)
            val port = exchange.localAddress.port
            exchange.responseHeaders.add("Location", "http://127.0.0.1:$port/cross-final.m3u8")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/cross-final.m3u8") { exchange ->
            recordHeaders(exchange)
            respond(exchange, 200, masterBody)
        }
        server.createContext("/redirect-port.m3u8") { exchange ->
            recordHeaders(exchange)
            val target = portRedirectTarget
            if (target.isBlank()) {
                respond(exchange, 500, "unset")
            } else {
                exchange.responseHeaders.add("Location", target)
                exchange.sendResponseHeaders(302, -1)
                exchange.close()
            }
        }
        server.createContext("/loop.m3u8") { exchange ->
            recordHeaders(exchange)
            exchange.responseHeaders.add("Location", "/loop.m3u8")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/slow-loop.m3u8") { exchange ->
            recordHeaders(exchange)
            Thread.sleep(120)
            exchange.responseHeaders.add("Location", "/slow-loop.m3u8")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/cdn/path/master.m3u8") { exchange ->
            recordHeaders(exchange)
            respond(exchange, 200, masterBody)
        }
        server.createContext("/cdn/path/720p/index.m3u8") { exchange ->
            recordHeaders(exchange)
            respond(exchange, 200, mediaBody)
        }
        server.createContext("/error.m3u8") { exchange ->
            recordHeaders(exchange)
            respond(exchange, 404, "missing")
        }
        server.createContext("/large.m3u8") { exchange ->
            recordHeaders(exchange)
            respond(exchange, 200, "#EXTM3U\n" + "x".repeat(MAX_PLAYLIST_BODY_BYTES + 1000))
        }
        server.createContext("/slow.m3u8") { exchange ->
            recordHeaders(exchange)
            Thread.sleep(600)
            respond(exchange, 200, mediaBody)
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
        executor.shutdownNow()
    }

    private fun playlist(url: String, headers: Map<String, String> = emptyMap()) =
        ResolvedEmbed(url = url, headers = headers, provider = "Provider")

    private fun recordHeaders(exchange: HttpExchange) {
        observedHeaders +=
            mapOf(
                "Host" to exchange.requestHeaders.getFirst("Host").orEmpty(),
                "Referer" to exchange.requestHeaders.getFirst("Referer").orEmpty(),
                "Origin" to exchange.requestHeaders.getFirst("Origin").orEmpty(),
                "User-Agent" to exchange.requestHeaders.getFirst("User-Agent").orEmpty(),
                "Cookie" to exchange.requestHeaders.getFirst("Cookie").orEmpty(),
                "Authorization" to exchange.requestHeaders.getFirst("Authorization").orEmpty(),
                "Proxy-Authorization" to
                    exchange.requestHeaders.getFirst("Proxy-Authorization").orEmpty()
            )
    }

    private fun respond(exchange: HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray()
        exchange.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl")
        exchange.sendResponseHeaders(code, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
        exchange.close()
    }

    @Test(timeout = 10_000)
    fun redirects_are_followed_and_headers_and_final_url_are_preserved() = runBlocking {
        val fetcher = PlaylistBodyFetcher()
        val headers =
            mapOf(
                "Referer" to "https://embed.example/",
                "Origin" to "https://embed.example",
                "Cookie" to "sid=abc",
                "Authorization" to "Bearer same-host",
                "Proxy-Authorization" to "Basic same-proxy"
            )

        val document = fetcher.fetch(playlist("$baseUrl/redirect/master.m3u8", headers))

        assertNotNull(document)
        assertEquals("$baseUrl/cdn/path/master.m3u8", document!!.finalUrl)
        assertTrue(document.body.contains("#EXT-X-STREAM-INF"))
        assertEquals(2, observedHeaders.size)
        assertTrue(
            observedHeaders.all {
                it["Referer"] == "https://embed.example/" &&
                    it["Origin"] == "https://embed.example" &&
                    it["Cookie"] == "sid=abc" &&
                    it["Authorization"] == "Bearer same-host" &&
                    it["Proxy-Authorization"] == "Basic same-proxy" &&
                    it["User-Agent"] == Http.UA
            }
        )
    }

    @Test(timeout = 10_000)
    fun cross_host_redirects_drop_cookie_and_auth_headers_but_keep_referer_origin_and_ua() =
        runBlocking {
            val fetcher = PlaylistBodyFetcher()
            val headers =
                mapOf(
                    "Referer" to "https://embed.example/",
                    "Origin" to "https://embed.example",
                    "Cookie" to "sid=secret",
                    "Authorization" to "Bearer secret",
                    "Proxy-Authorization" to "Basic secret-proxy"
                )
            val port = server.address.port

            val document =
                fetcher.fetch(
                    playlist("http://localhost:$port/redirect-cross.m3u8", headers)
                )

            assertNotNull(document)
            assertEquals("http://127.0.0.1:$port/cross-final.m3u8", document!!.finalUrl)
            assertEquals(2, observedHeaders.size)
            val first = observedHeaders[0]
            val finalRequest = observedHeaders[1]
            assertTrue(first["Host"].orEmpty().startsWith("localhost"))
            assertTrue(finalRequest["Host"].orEmpty().startsWith("127.0.0.1"))
            assertEquals("sid=secret", first["Cookie"])
            assertEquals("Bearer secret", first["Authorization"])
            assertEquals("Basic secret-proxy", first["Proxy-Authorization"])
            assertEquals("", finalRequest["Cookie"])
            assertEquals("", finalRequest["Authorization"])
            assertEquals("", finalRequest["Proxy-Authorization"])
            assertEquals("https://embed.example/", finalRequest["Referer"])
            assertEquals("https://embed.example", finalRequest["Origin"])
            assertEquals(Http.UA, finalRequest["User-Agent"])
        }

    @Test(timeout = 10_000)
    fun same_host_port_change_strips_cookie_and_auth_headers() = runBlocking {
        val second = HttpServer.create(InetSocketAddress("0.0.0.0", 0), 0)
        second.executor = executor
        second.createContext("/port-final.m3u8") { exchange ->
            recordHeaders(exchange)
            respond(exchange, 200, masterBody)
        }
        second.start()
        try {
            val secondPort = second.address.port
            val target = "http://127.0.0.1:$secondPort/port-final.m3u8"
            portRedirectTarget = target
            val headers =
                mapOf(
                    "Referer" to "https://embed.example/",
                    "Origin" to "https://embed.example",
                    "Cookie" to "sid=port",
                    "Authorization" to "Bearer port",
                    "Proxy-Authorization" to "Basic port-proxy"
                )

            val document =
                PlaylistBodyFetcher()
                    .fetch(playlist("$baseUrl/redirect-port.m3u8", headers))

            assertNotNull(document)
            assertEquals(target, document!!.finalUrl)
            assertEquals(2, observedHeaders.size)
            val finalRequest = observedHeaders[1]
            assertEquals("sid=port", observedHeaders[0]["Cookie"])
            assertEquals("", finalRequest["Cookie"])
            assertEquals("", finalRequest["Authorization"])
            assertEquals("", finalRequest["Proxy-Authorization"])
            assertEquals("https://embed.example/", finalRequest["Referer"])
            assertEquals("https://embed.example", finalRequest["Origin"])
            assertEquals(Http.UA, finalRequest["User-Agent"])
        } finally {
            portRedirectTarget = ""
            second.stop(0)
        }
    }

    @Test(timeout = 10_000)
    fun redirect_loop_is_bounded_and_returns_null_promptly() = runBlocking {
        val startedAt = System.currentTimeMillis()

        val result = PlaylistBodyFetcher().fetch(playlist("$baseUrl/loop.m3u8"))

        val elapsed = System.currentTimeMillis() - startedAt
        assertNull(result)
        assertEquals(11, observedHeaders.size)
        assertTrue("redirect loop took ${elapsed}ms", elapsed < 2_000L)
    }

    @Test(timeout = 10_000)
    fun total_timeout_bounds_slow_redirect_chain() = runBlocking {
        val startedAt = System.currentTimeMillis()

        val result =
            PlaylistBodyFetcher(totalTimeoutMs = 350L)
                .fetch(playlist("$baseUrl/slow-loop.m3u8"))

        val elapsed = System.currentTimeMillis() - startedAt
        assertNull(result)
        assertTrue("slow redirect chain took ${elapsed}ms", elapsed < 1_000L)
        assertTrue(
            "total timeout should stop before the redirect cap, got ${observedHeaders.size}",
            observedHeaders.size < 11
        )
    }

    @Test(timeout = 10_000)
    fun cross_host_sanitizer_drops_sensitive_headers_on_any_origin_change() {
        val headers =
            mapOf(
                "Cookie" to "sid=1",
                "Authorization" to "Bearer x",
                "Proxy-Authorization" to "Basic proxy",
                "Referer" to "https://embed.example/",
                "Origin" to "https://embed.example"
            )
        val httpsRequest =
            PlaylistBodyFetcher().buildRequest(playlist("https://cdn.example/master.m3u8", headers))
        val initial = "https://cdn.example/other".toHttpUrl()

        val sameOrigin = sanitizeCrossHostRedirect(httpsRequest, initial)
        assertEquals("sid=1", sameOrigin.header("Cookie"))
        assertEquals("Bearer x", sameOrigin.header("Authorization"))
        assertEquals("Basic proxy", sameOrigin.header("Proxy-Authorization"))

        val sameOriginExplicitPort =
            sanitizeCrossHostRedirect(httpsRequest, "https://cdn.example:443/other".toHttpUrl())
        assertEquals("sid=1", sameOriginExplicitPort.header("Cookie"))

        val schemeChanged =
            sanitizeCrossHostRedirect(
                PlaylistBodyFetcher()
                    .buildRequest(playlist("http://cdn.example/master.m3u8", headers)),
                initial
            )
        assertNull(schemeChanged.header("Cookie"))
        assertNull(schemeChanged.header("Authorization"))
        assertNull(schemeChanged.header("Proxy-Authorization"))
        assertEquals("https://embed.example/", schemeChanged.header("Referer"))
        assertEquals("https://embed.example", schemeChanged.header("Origin"))

        val portChanged =
            sanitizeCrossHostRedirect(
                PlaylistBodyFetcher()
                    .buildRequest(playlist("https://cdn.example:8443/master.m3u8", headers)),
                initial
            )
        assertNull(portChanged.header("Cookie"))
        assertNull(portChanged.header("Authorization"))
        assertNull(portChanged.header("Proxy-Authorization"))

        val crossHost =
            sanitizeCrossHostRedirect(
                PlaylistBodyFetcher()
                    .buildRequest(playlist("https://other.example/master.m3u8", headers)),
                initial
            )
        assertNull(crossHost.header("Cookie"))
        assertNull(crossHost.header("Authorization"))
        assertNull(crossHost.header("Proxy-Authorization"))
        assertEquals("https://embed.example/", crossHost.header("Referer"))
    }

    @Test(timeout = 10_000)
    fun a_custom_user_agent_is_forwarded_without_being_replaced() = runBlocking {
        val fetcher = PlaylistBodyFetcher()

        fetcher.fetch(
            playlist(
                "$baseUrl/cdn/path/720p/index.m3u8",
                mapOf("User-Agent" to "MieruTest/1.0")
            )
        )

        assertEquals("MieruTest/1.0", observedHeaders.single()["User-Agent"])
    }

    @Test(timeout = 10_000)
    fun non_2xx_responses_return_null() = runBlocking {
        val result = PlaylistBodyFetcher().fetch(playlist("$baseUrl/error.m3u8"))

        assertNull(result)
    }

    @Test(timeout = 10_000)
    fun timeouts_return_null_safely() = runBlocking {
        val shortTimeout =
            OkHttpClient.Builder()
                .connectTimeout(150, TimeUnit.MILLISECONDS)
                .readTimeout(150, TimeUnit.MILLISECONDS)
                .callTimeout(150, TimeUnit.MILLISECONDS)
                .build()

        val result = PlaylistBodyFetcher(shortTimeout).fetch(playlist("$baseUrl/slow.m3u8"))

        assertNull(result)
    }

    @Test(timeout = 10_000)
    fun oversized_bodies_are_capped_at_the_configured_limit() = runBlocking {
        val document = PlaylistBodyFetcher().fetch(playlist("$baseUrl/large.m3u8"))

        assertNotNull(document)
        assertEquals(MAX_PLAYLIST_BODY_BYTES, document!!.body.length)
        assertTrue(document.body.startsWith("#EXTM3U"))
    }

    @Test(timeout = 10_000)
    fun redirected_master_and_relative_variant_are_classified_through_the_real_fetcher() =
        runBlocking {
            val fetcher = PlaylistBodyFetcher()
            val master = playlist("$baseUrl/redirect/master.m3u8")
            val variant = playlist("$baseUrl/cdn/path/720p/index.m3u8")

            val result = keepTopLevelPlaylists(listOf(master, variant)) { fetcher.fetch(it) }

            assertEquals(listOf(master.url), result.map { it.url })
        }
}
