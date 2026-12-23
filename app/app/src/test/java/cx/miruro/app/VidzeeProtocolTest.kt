package cx.miruro.app

import cx.miruro.app.data.embed.ProviderResponse
import cx.miruro.app.data.embed.VidzeeResolver
import cx.miruro.app.data.embed.VidzeeRoute
import cx.miruro.app.data.embed.VidzeeStreamData
import cx.miruro.app.data.embed.mergeVidzeeHeaders
import cx.miruro.app.data.embed.parseVidzeeLanguages
import cx.miruro.app.data.embed.parseVidzeeRoute
import cx.miruro.app.data.embed.parseVidzeeStream
import cx.miruro.app.data.embed.resolveVidzee
import cx.miruro.app.data.embed.vidzeeEmbed
import cx.miruro.app.data.embed.vidzeeLanguagesUrl
import cx.miruro.app.data.embed.vidzeeServers
import cx.miruro.app.data.embed.vidzeeStreamUrl
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The player.vidzee.wtf direct protocol, off the network: routes, servers, requests and headers. */
class VidzeeProtocolTest {

    private val movieRoute = VidzeeRoute("movie", "155")
    private val tvRoute = VidzeeRoute("tv", "73375", 2, 1)
    private val peakResponse =
        """
        {"language":"Auto","url":"https://planetaryodyssey.xyz/movie/pGUbZIrGbY_OPH1Z4s3xacT746nXw_17fZjU_CRsnFQ.vOuG-1Qc/bigtits.m3u8","headers":{}}
        """
            .trimIndent()
    private val v4EnglishResponse =
        """
        {"language":"English","url":"https://i-arch-400.limtx454mso.com/stream2/movie/155/index.m3u8","headers":{"Referer":"https://quske451vub.com/"}}
        """
            .trimIndent()

    @Test
    fun routes_and_hosts_match_vidzee_embed_urls() {
        assertEquals(
            movieRoute,
            parseVidzeeRoute("https://player.vidzee.wtf/embed/movie/155?color=0278fd")
        )
        assertEquals(
            tvRoute,
            parseVidzeeRoute("https://player.vidzee.wtf/embed/tv/73375/2/1?color=0278fd")
        )
        assertEquals(movieRoute, parseVidzeeRoute("https://player.vidzee.wtf/movie/155"))
        assertNull(parseVidzeeRoute("https://player.vidzee.wtf/embed/tv/73375/2"))
        assertNull(parseVidzeeRoute("https://player.vidzee.wtf/embed/movie/abc"))
        assertNull(parseVidzeeRoute("https://player.vidzee.wtf/"))
        assertTrue(VidzeeResolver.supports("https://player.vidzee.wtf/embed/movie/155"))
        assertFalse(VidzeeResolver.supports("https://vidzee.wtf/embed/movie/155"))
        assertFalse(VidzeeResolver.supports("https://vidy.st/movie/155"))
    }

    @Test
    fun server_enumeration_adds_acme_children_only_when_languages_exist() {
        val fixed = vidzeeServers(emptyList())
        assertEquals(
            listOf("peak", "dcloud", "tik", "v6:Hindi", "v6:English"),
            fixed.map { it.id }
        )
        assertEquals("Peak", fixed.first().label)
        assertEquals("TCloud", fixed.first { it.id == "tik" }.label)
        assertEquals("Hindi", fixed.first { it.id == "v6:Hindi" }.label)

        val withLanguages = vidzeeServers(listOf("Hindi", "English", "Hindi", " "))
        assertEquals(
            listOf(
                "peak",
                "dcloud",
                "v4:Hindi",
                "v4:English",
                "tik",
                "v6:Hindi",
                "v6:English"
            ),
            withLanguages.map { it.id }
        )
        assertEquals("Acme · Hindi", withLanguages.first { it.id == "v4:Hindi" }.label)
        assertEquals("Acme · English", withLanguages.first { it.id == "v4:English" }.label)
    }

    @Test
    fun request_urls_omit_the_encrypted_e_flag() {
        val movie = vidzeeStreamUrl(movieRoute, "peak")
        assertEquals("https://core.vidzee.wtf/streams/movie/155?s=peak", movie.toString())
        assertEquals(setOf("s"), movie.queryParameterNames)
        assertNull(movie.queryParameter("e"))

        val tv = vidzeeStreamUrl(tvRoute, "v4:English")
        assertEquals("core.vidzee.wtf", tv.host)
        assertEquals("/streams/tv/73375/2/1", tv.encodedPath)
        assertEquals("v4:English", tv.queryParameter("s"))
        assertEquals(setOf("s"), tv.queryParameterNames)
        assertNull(tv.queryParameter("e"))
        assertFalse(tv.encodedQuery.orEmpty().contains("e="))

        assertEquals(
            "https://core.vidzee.wtf/streams/languages/movie/155",
            vidzeeLanguagesUrl(movieRoute).toString()
        )
        assertEquals(
            "https://core.vidzee.wtf/streams/languages/tv/73375/2/1",
            vidzeeLanguagesUrl(tvRoute).toString()
        )
    }

    @Test
    fun language_response_parses_object_and_array_shapes() {
        assertEquals(
            listOf("Hindi", "English"),
            parseVidzeeLanguages("""{"languages":["Hindi"," English ","","Hindi"]}""")
        )
        assertEquals(
            listOf("Hindi", "English"),
            parseVidzeeLanguages("""["Hindi","English",3,null]""")
        )
        assertTrue(parseVidzeeLanguages("""{"languages":[]}""").isEmpty())
        assertTrue(parseVidzeeLanguages("").isEmpty())
        assertTrue(parseVidzeeLanguages("not json").isEmpty())
        assertTrue(parseVidzeeLanguages("""{"other":[]}""").isEmpty())
    }

    @Test
    fun stream_response_parses_plain_json_and_rejects_errors_and_encrypted_payloads() {
        val peak = parseVidzeeStream(peakResponse)!!
        assertEquals(
            "https://planetaryodyssey.xyz/movie/pGUbZIrGbY_OPH1Z4s3xacT746nXw_17fZjU_CRsnFQ.vOuG-1Qc/bigtits.m3u8",
            peak.url
        )
        assertEquals("Auto", peak.language)
        assertTrue(peak.headers.isEmpty())

        val v4 = parseVidzeeStream(v4EnglishResponse)!!
        assertEquals("English", v4.language)
        assertEquals("https://quske451vub.com/", v4.headers["Referer"])

        val noLanguage = parseVidzeeStream("""{"url":"https://cdn.example/a.m3u8"}""")!!
        assertEquals("Auto", noLanguage.language)

        assertNull(parseVidzeeStream("""{"error":"No stream"}"""))
        assertNull(parseVidzeeStream("""{"c":"JHd/O54eLA5vxsCt"}"""))
        assertNull(parseVidzeeStream(""))
        assertNull(parseVidzeeStream("not json"))
    }

    @Test
    fun headers_default_to_player_origin_and_referer_and_allow_stream_override() {
        assertEquals(
            mapOf(
                "Origin" to "https://player.vidzee.wtf",
                "Referer" to "https://player.vidzee.wtf/"
            ),
            mergeVidzeeHeaders(emptyMap())
        )

        val merged =
            mergeVidzeeHeaders(
                mapOf(
                    "referer" to "https://quske451vub.com/",
                    "X-Token" to "abc"
                )
            )
        assertEquals("https://quske451vub.com/", headerValue(merged, "Referer"))
        assertEquals("https://player.vidzee.wtf", headerValue(merged, "Origin"))
        assertEquals("abc", merged["X-Token"])
        assertEquals(1, merged.keys.count { it.equals("Referer", ignoreCase = true) })
    }

    @Test
    fun stream_maps_to_embed_with_unique_server_identity_and_merged_headers() {
        val peak = vidzeeEmbed(
            vidzeeServers(emptyList()).first(),
            VidzeeStreamData("https://cdn.example/a.m3u8", "Auto", emptyMap()),
            "Main 6"
        )
        assertEquals("Main 6 · Peak", peak.provider)
        assertEquals("peak", peak.server)
        assertEquals("Auto", peak.language)
        assertEquals("https://cdn.example/a.m3u8", peak.url)
        assertEquals("https://player.vidzee.wtf", peak.headers["Origin"])
        assertEquals("https://player.vidzee.wtf/", peak.headers["Referer"])

        val servers = vidzeeServers(listOf("English", "Hindi")).associateBy { it.id }
        val v4 = vidzeeEmbed(
            servers.getValue("v4:English"),
            VidzeeStreamData(
                "https://cdn.example/v4.m3u8",
                "English",
                mapOf("Referer" to "https://quske451vub.com/")
            ),
            "Main 6"
        )
        assertEquals("Main 6 · Acme · English", v4.provider)
        assertEquals("v4:English", v4.server)
        assertEquals("English", v4.language)
        assertEquals("https://quske451vub.com/", v4.headers["Referer"])
        assertEquals("https://player.vidzee.wtf", v4.headers["Origin"])

        val v6Hindi = vidzeeEmbed(
            servers.getValue("v6:Hindi"),
            VidzeeStreamData("https://cdn.example/same.m3u8", "Hindi", emptyMap()),
            "Main 6"
        )
        val v4Hindi = vidzeeEmbed(
            servers.getValue("v4:Hindi"),
            VidzeeStreamData("https://cdn.example/same.m3u8", "Hindi", emptyMap()),
            "Main 6"
        )
        assertNotEquals(v6Hindi.sourceId, v4Hindi.sourceId)
    }

    @Test
    fun http_flow_enumerates_servers_fetches_acme_and_skips_unavailable() = runBlocking {
        val requests = Collections.synchronizedList(mutableListOf<HttpUrl>())

        val result =
            resolveVidzee(
                embedUrl = "https://player.vidzee.wtf/embed/movie/155",
                label = "Main 6",
                fetch = { url ->
                    requests += url
                    when {
                        url.encodedPath == "/streams/languages/movie/155" ->
                            ProviderResponse(200, """{"languages":["Hindi","English"]}""")

                        url.encodedPath == "/streams/movie/155" &&
                            url.queryParameter("s") == "peak" ->
                            ProviderResponse(200, peakResponse)

                        url.encodedPath == "/streams/movie/155" &&
                            url.queryParameter("s") == "dcloud" ->
                            ProviderResponse(502, "error code: 502")

                        url.encodedPath == "/streams/movie/155" &&
                            url.queryParameter("s") == "tik" ->
                            ProviderResponse(520, "error code: 520")

                        url.encodedPath == "/streams/movie/155" &&
                            url.queryParameter("s") == "v4:English" ->
                            ProviderResponse(200, v4EnglishResponse)

                        url.encodedPath == "/streams/movie/155" &&
                            url.queryParameter("s") == "v4:Hindi" ->
                            ProviderResponse(502, "")

                        else -> ProviderResponse(404, """{"error":"No stream"}""")
                    }
                },
                languageTimeoutMs = 1_000L,
                languageRetryDelayMs = 0L,
                serverRetryDelayMs = 0L,
                serverConcurrency = 2
            )

        assertEquals(listOf("Main 6 · Peak", "Main 6 · Acme · English"), result.map { it.provider })
        val peak = result.first()
        assertEquals("peak", peak.server)
        assertEquals("Auto", peak.language)
        assertEquals("https://player.vidzee.wtf/", peak.headers["Referer"])
        val v4 = result.last()
        assertEquals("v4:English", v4.server)
        assertEquals("https://quske451vub.com/", headerValue(v4.headers, "Referer"))
        assertEquals("https://player.vidzee.wtf", headerValue(v4.headers, "Origin"))

        assertEquals(
            1,
            requests.count { it.encodedPath == "/streams/languages/movie/155" }
        )
        assertTrue(requests.all { it.queryParameter("e") == null })
        assertTrue(requests.any { it.queryParameter("s") == "v4:English" })
        assertTrue(requests.any { it.queryParameter("s") == "v6:English" })
    }

    @Test
    fun tv_route_uses_season_and_episode_and_empty_languages_skips_acme() = runBlocking {
        val requests = Collections.synchronizedList(mutableListOf<HttpUrl>())

        val result =
            resolveVidzee(
                embedUrl = "https://player.vidzee.wtf/embed/tv/73375/2/1",
                label = "Main 6",
                fetch = { url ->
                    requests += url
                    when {
                        url.encodedPath == "/streams/languages/tv/73375/2/1" ->
                            ProviderResponse(200, """{"languages":[]}""")

                        url.encodedPath == "/streams/tv/73375/2/1" &&
                            url.queryParameter("s") == "peak" ->
                            ProviderResponse(
                                200,
                                """{"language":"Auto","url":"https://cdn.example/tv.m3u8","headers":{}}"""
                            )

                        else -> ProviderResponse(404, """{"error":"No stream"}""")
                    }
                },
                languageTimeoutMs = 1_000L,
                languageRetryDelayMs = 0L,
                serverRetryDelayMs = 0L
            )

        assertEquals(listOf("Main 6 · Peak"), result.map { it.provider })
        assertEquals("https://cdn.example/tv.m3u8", result.single().url)
        assertEquals(
            1,
            requests.count { it.encodedPath == "/streams/languages/tv/73375/2/1" }
        )
        assertTrue(requests.none { it.queryParameter("s")?.startsWith("v4:") == true })
        assertTrue(requests.all { it.queryParameter("e") == null })
    }

    @Test
    fun failing_languages_lookup_does_not_block_fixed_servers_and_empty_misses_return_empty() =
        runBlocking {
            val requests = Collections.synchronizedList(mutableListOf<HttpUrl>())
            val withLanguagesFailure =
                resolveVidzee(
                    embedUrl = "https://player.vidzee.wtf/embed/movie/155",
                    label = "Main 6",
                    fetch = { url ->
                        requests += url
                        when {
                            url.encodedPath.startsWith("/streams/languages/") ->
                                ProviderResponse(502, "bad gateway")

                            url.encodedPath == "/streams/movie/155" &&
                                url.queryParameter("s") == "peak" ->
                                ProviderResponse(200, peakResponse)

                            else -> ProviderResponse(404, """{"error":"No stream"}""")
                        }
                    },
                    languageTimeoutMs = 1_000L,
                    languageRetryDelayMs = 0L,
                    serverRetryDelayMs = 0L
                )
            assertEquals(listOf("Main 6 · Peak"), withLanguagesFailure.map { it.provider })
            assertTrue(requests.none { it.queryParameter("s")?.startsWith("v4:") == true })

            val allMiss =
                resolveVidzee(
                    embedUrl = "https://player.vidzee.wtf/embed/movie/155",
                    label = "Main 6",
                    fetch = { url ->
                        if (url.encodedPath.startsWith("/streams/languages/")) {
                            ProviderResponse(200, """{"languages":[]}""")
                        } else {
                            ProviderResponse(404, "")
                        }
                    },
                    languageTimeoutMs = 1_000L,
                    languageRetryDelayMs = 0L,
                    serverRetryDelayMs = 0L
                )
            assertTrue(allMiss.isEmpty())
        }

    @Test
    fun server_5xx_is_retried_once_and_then_succeeds() = runBlocking {
        val counts = ConcurrentHashMap<String, AtomicInteger>()
        val logs = Collections.synchronizedList(mutableListOf<String>())
        val requests = Collections.synchronizedList(mutableListOf<HttpUrl>())
        val dcloudResponse =
            """{"language":"Auto","url":"https://cdn.example/dcloud.m3u8","headers":{}}"""

        val result =
            resolveVidzee(
                embedUrl = "https://player.vidzee.wtf/embed/movie/155",
                label = "Main 6",
                fetch = { url ->
                    requests += url
                    val server = url.queryParameter("s")
                    when {
                        url.encodedPath.startsWith("/streams/languages/") ->
                            ProviderResponse(200, """{"languages":[]}""")

                        server == "dcloud" -> {
                            val attempt = counts.getOrPut("dcloud") {
                                AtomicInteger(0)
                            }.incrementAndGet()
                            if (attempt == 1) {
                                ProviderResponse(520, "error code: 520")
                            } else {
                                ProviderResponse(200, dcloudResponse)
                            }
                        }

                        server != null -> {
                            counts.getOrPut(server) { AtomicInteger(0) }.incrementAndGet()
                            ProviderResponse(404, """{"error":"No stream"}""")
                        }

                        else -> ProviderResponse(404, """{"error":"No stream"}""")
                    }
                },
                languageTimeoutMs = 1_000L,
                languageRetryDelayMs = 0L,
                serverRetryDelayMs = 0L,
                onLog = { logs += it }
            )

        assertEquals(listOf("Main 6 · Dcloud"), result.map { it.provider })
        assertEquals("dcloud", result.single().server)
        assertEquals(2, counts["dcloud"]?.get())
        assertEquals(1, counts["peak"]?.get())
        assertTrue(requests.all { it.queryParameter("e") == null })
        assertTrue(logs.any { it.contains("server=dcloud outcome=found status=200 attempts=2") })
        assertTrue(logs.any { it.contains("servers=5 found=1 skipped=4") })
    }

    @Test
    fun persistent_5xx_is_retried_once_and_skipped_without_crashing() = runBlocking {
        val peakAttempts = AtomicInteger(0)
        val logs = Collections.synchronizedList(mutableListOf<String>())

        val result =
            resolveVidzee(
                embedUrl = "https://player.vidzee.wtf/embed/movie/155",
                label = "Main 6",
                fetch = { url ->
                    val server = url.queryParameter("s")
                    when {
                        url.encodedPath.startsWith("/streams/languages/") ->
                            ProviderResponse(200, """{"languages":[]}""")

                        server == "peak" -> {
                            peakAttempts.incrementAndGet()
                            ProviderResponse(520, "error code: 520")
                        }

                        else -> ProviderResponse(404, """{"error":"No stream"}""")
                    }
                },
                languageTimeoutMs = 1_000L,
                languageRetryDelayMs = 0L,
                serverRetryDelayMs = 0L,
                onLog = { logs += it }
            )

        assertTrue(result.isEmpty())
        assertEquals(2, peakAttempts.get())
        assertTrue(
            logs.any {
                it.contains(
                    "server=peak outcome=skipped status=520 attempts=2 reason=http-520"
                )
            }
        )
        assertTrue(
            logs.any {
                it.contains("servers=5 found=0 skipped=5") && it.contains("http-520=1")
            }
        )
    }

    @Test
    fun not_found_and_encrypted_payload_are_not_retried() = runBlocking {
        val counts = ConcurrentHashMap<String, AtomicInteger>()
        val requests = Collections.synchronizedList(mutableListOf<HttpUrl>())
        val logs = Collections.synchronizedList(mutableListOf<String>())

        val result =
            resolveVidzee(
                embedUrl = "https://player.vidzee.wtf/embed/movie/155",
                label = "Main 6",
                fetch = { url ->
                    requests += url
                    val server = url.queryParameter("s")
                    when {
                        url.encodedPath.startsWith("/streams/languages/") ->
                            ProviderResponse(200, """{"languages":[]}""")

                        server != null -> {
                            counts.getOrPut(server) { AtomicInteger(0) }.incrementAndGet()
                            when (server) {
                                "v6:English" ->
                                    ProviderResponse(200, """{"c":"JHd/O54eLA5vxsCt"}""")

                                else -> ProviderResponse(404, """{"error":"No stream"}""")
                            }
                        }

                        else -> ProviderResponse(404, """{"error":"No stream"}""")
                    }
                },
                languageTimeoutMs = 1_000L,
                languageRetryDelayMs = 0L,
                serverRetryDelayMs = 0L,
                onLog = { logs += it }
            )

        assertTrue(result.isEmpty())
        assertEquals(1, counts["peak"]?.get())
        assertEquals(1, counts["v6:English"]?.get())
        assertEquals(1, counts["dcloud"]?.get())
        assertTrue(requests.all { it.queryParameter("e") == null })
        assertTrue(
            logs.any {
                it.contains("server=peak outcome=skipped status=404 attempts=1 reason=http-404")
            }
        )
        assertTrue(
            logs.any {
                it.contains(
                    "server=v6:English outcome=skipped status=200 attempts=1 reason=encrypted"
                )
            }
        )
    }

    @Test
    fun language_lookup_5xx_is_retried_once_and_adds_acme_children() = runBlocking {
        val languageAttempts = AtomicInteger(0)
        val requests = Collections.synchronizedList(mutableListOf<HttpUrl>())
        val acmeResponse =
            """{"language":"Hindi","url":"https://cdn.example/acme.m3u8","headers":{"Referer":"https://quske451vub.com/"}}"""

        val result =
            resolveVidzee(
                embedUrl = "https://player.vidzee.wtf/embed/movie/155",
                label = "Main 6",
                fetch = { url ->
                    requests += url
                    when {
                        url.encodedPath == "/streams/languages/movie/155" -> {
                            val attempt = languageAttempts.incrementAndGet()
                            if (attempt == 1) {
                                ProviderResponse(503, "busy")
                            } else {
                                ProviderResponse(200, """{"languages":["Hindi"]}""")
                            }
                        }

                        url.queryParameter("s") == "peak" -> ProviderResponse(200, peakResponse)

                        url.queryParameter("s") == "v4:Hindi" ->
                            ProviderResponse(200, acmeResponse)

                        else -> ProviderResponse(404, """{"error":"No stream"}""")
                    }
                },
                languageTimeoutMs = 1_000L,
                languageRetryDelayMs = 0L,
                serverRetryDelayMs = 0L
            )

        assertEquals(
            listOf("Main 6 · Peak", "Main 6 · Acme · Hindi"),
            result.map { it.provider }
        )
        assertEquals("v4:Hindi", result.last().server)
        assertEquals(2, languageAttempts.get())
        assertEquals(
            2,
            requests.count { it.encodedPath == "/streams/languages/movie/155" }
        )
        assertTrue(requests.all { it.queryParameter("e") == null })
    }

    @Test
    fun slow_language_lookup_times_out_without_blocking_fixed_servers() = runBlocking {
        val languageRequests = AtomicInteger(0)
        val acmeRequests = AtomicInteger(0)

        val result =
            resolveVidzee(
                embedUrl = "https://player.vidzee.wtf/embed/movie/155",
                label = "Main 6",
                fetch = { url ->
                    when {
                        url.encodedPath == "/streams/languages/movie/155" -> {
                            languageRequests.incrementAndGet()
                            delay(300L)
                            ProviderResponse(200, """{"languages":["Hindi"]}""")
                        }

                        url.queryParameter("s")?.startsWith("v4:") == true -> {
                            acmeRequests.incrementAndGet()
                            ProviderResponse(404, """{"error":"No stream"}""")
                        }

                        url.queryParameter("s") == "peak" -> ProviderResponse(200, peakResponse)

                        else -> ProviderResponse(404, """{"error":"No stream"}""")
                    }
                },
                languageTimeoutMs = 80L,
                languageRetryDelayMs = 0L,
                serverRetryDelayMs = 0L
            )

        assertEquals(listOf("Main 6 · Peak"), result.map { it.provider })
        assertEquals("timeout must not retry the language call", 1, languageRequests.get())
        assertEquals(0, acmeRequests.get())
    }

    @Test
    fun full_server_enumeration_attempts_all_servers_and_isolates_failures() = runBlocking {
        val counts = ConcurrentHashMap<String, AtomicInteger>()
        val logs = Collections.synchronizedList(mutableListOf<String>())
        val requests = Collections.synchronizedList(mutableListOf<HttpUrl>())
        val simple = { language: String, url: String ->
            """{"language":"$language","url":"$url","headers":{}}"""
        }

        val result =
            resolveVidzee(
                embedUrl = "https://player.vidzee.wtf/embed/movie/155",
                label = "Main 6",
                fetch = { url ->
                    requests += url
                    val server = url.queryParameter("s")
                    when {
                        url.encodedPath == "/streams/languages/movie/155" ->
                            ProviderResponse(200, """{"languages":["Hindi","English"]}""")

                        server != null -> {
                            counts.getOrPut(server) { AtomicInteger(0) }.incrementAndGet()
                            when (server) {
                                "peak" -> throw RuntimeException("boom")

                                "dcloud" ->
                                    ProviderResponse(
                                        200,
                                        simple("Auto", "https://cdn.example/dcloud.m3u8")
                                    )

                                "v4:Hindi" ->
                                    ProviderResponse(
                                        200,
                                        simple("Hindi", "https://cdn.example/v4hi.m3u8")
                                    )

                                "v6:Hindi" ->
                                    ProviderResponse(
                                        200,
                                        simple("Hindi", "https://cdn.example/v6hi.m3u8")
                                    )

                                "v4:English" -> ProviderResponse(520, "error code: 520")

                                else -> ProviderResponse(404, """{"error":"No stream"}""")
                            }
                        }

                        else -> ProviderResponse(404, """{"error":"No stream"}""")
                    }
                },
                languageTimeoutMs = 1_000L,
                languageRetryDelayMs = 0L,
                serverRetryDelayMs = 0L,
                serverConcurrency = 2,
                onLog = { logs += it }
            )

        assertEquals(
            listOf("Main 6 · Dcloud", "Main 6 · Acme · Hindi", "Main 6 · Hindi"),
            result.map { it.provider }
        )
        assertEquals(
            setOf("peak", "dcloud", "v4:Hindi", "v4:English", "tik", "v6:Hindi", "v6:English"),
            counts.keys
        )
        assertEquals(2, counts["peak"]?.get())
        assertEquals(2, counts["v4:English"]?.get())
        assertEquals(1, counts["dcloud"]?.get())
        assertEquals(1, counts["v4:Hindi"]?.get())
        assertEquals("https://player.vidzee.wtf/", result.first().headers["Referer"])
        assertTrue(requests.all { it.queryParameter("e") == null })
        assertTrue(
            logs.any {
                it.contains("servers=7 found=3 skipped=4") &&
                    it.contains("http-404=2") &&
                    it.contains("http-520=1") &&
                    it.contains("network-error=1")
            }
        )
    }

    private fun headerValue(headers: Map<String, String>, name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}
