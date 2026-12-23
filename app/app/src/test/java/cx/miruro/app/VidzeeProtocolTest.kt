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
                languageTimeoutMs = 1_000L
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
                    languageTimeoutMs = 1_000L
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
                    languageTimeoutMs = 1_000L
                )
            assertTrue(allMiss.isEmpty())
        }

    private fun headerValue(headers: Map<String, String>, name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}
