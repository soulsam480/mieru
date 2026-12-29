package cx.miruro.app

import cx.miruro.app.data.embed.ProviderResponse
import cx.miruro.app.data.embed.StreamHealthCheck
import cx.miruro.app.data.embed.VIDY_SERVERS
import cx.miruro.app.data.embed.VidyCrypto
import cx.miruro.app.data.embed.VidyMetadata
import cx.miruro.app.data.embed.VidyPayload
import cx.miruro.app.data.embed.VidyResolver
import cx.miruro.app.data.embed.VidyRoute
import cx.miruro.app.data.embed.VidySeedStore
import cx.miruro.app.data.embed.VidyServer
import cx.miruro.app.data.embed.VidySource
import cx.miruro.app.data.embed.parseVidyMetadata
import cx.miruro.app.data.embed.parseVidyPayload
import cx.miruro.app.data.embed.parseVidyRoute
import cx.miruro.app.data.embed.parseVidySeed
import cx.miruro.app.data.embed.resolveVidy
import cx.miruro.app.data.embed.vidyEmbeds
import cx.miruro.app.data.embed.vidyMetadataUrl
import cx.miruro.app.data.embed.vidySeedUrl
import cx.miruro.app.data.embed.vidySourceParams
import cx.miruro.app.data.embed.vidySourcesUrl
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The vidy.st direct protocol, off the network: mvm1 decryptor, routes, requests and mapping. */
class VidyProtocolTest {

    private fun resource(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) { "missing $name" }
            .use { it.readBytes().decodeToString() }

    private val seedA = "59932922.ZuwcAaTS2PAYBH-CHbobz4"
    private val seedB = "59932934.LPCr2IzYrF7V2luQqqpoqQ"
    private val miami = VIDY_SERVERS.first { it.name == "Miami" }
    private val movieRoute = VidyRoute("movie", "155")
    private val movieMeta =
        VidyMetadata(
            title = "The Dark Knight",
            originalTitle = "The Dark Knight",
            year = "2008",
            imdbId = "tt0468569",
            titleGerman = ""
        )
    private val movieMetadataJson =
        """
        {"id":155,"title":"The Dark Knight","original_title":"The Dark Knight",
         "release_date":"2008-07-16","imdb_id":"tt0468569"}
        """
            .trimIndent()

    @Test
    fun decrypts_the_captured_miami_movie_response() {
        val ciphertext = resource("vidy_miami_a.ciphertext.txt").trim()
        val plaintext = resource("vidy_miami_a.plaintext.json")

        val decrypted = VidyCrypto.decrypt(ciphertext, seedA, "155")

        assertEquals(plaintext, decrypted)
        val payload = parseVidyPayload(decrypted)
        assertNotNull(payload)
        assertEquals(
            listOf("1080p", "720p", "480p", "2160p"),
            payload!!.sources.map { it.quality }
        )
        assertTrue(payload.playlist.startsWith("https://moon.goldenkite.top/"))
        assertTrue(payload.playlist.contains("master.m3u8"))
    }

    @Test
    fun a_second_seed_decrypts_only_with_its_own_ciphertext() {
        val ciphertextA = resource("vidy_miami_a.ciphertext.txt").trim()
        val ciphertextB = resource("vidy_miami_b.ciphertext.txt").trim()
        val plaintextB = resource("vidy_miami_b.plaintext.json")

        assertEquals(plaintextB, VidyCrypto.decrypt(ciphertextB, seedB, "155"))
        assertThrows(IllegalArgumentException::class.java) {
            VidyCrypto.decrypt(ciphertextA, seedB, "155")
        }
    }

    @Test
    fun bad_or_short_ciphertext_is_rejected() {
        val ciphertext = resource("vidy_miami_a.ciphertext.txt").trim()
        val tampered = (if (ciphertext[0] == 'A') 'B' else 'A') + ciphertext.substring(1)
        val magicError =
            assertThrows(IllegalArgumentException::class.java) {
                VidyCrypto.decrypt(tampered, seedA, "155")
            }
        assertTrue(magicError.message!!.contains("bad seed or tampered payload"))
        assertThrows(IllegalArgumentException::class.java) {
            VidyCrypto.decrypt("AAAA", seedA, "155")
        }
        assertThrows(IllegalArgumentException::class.java) {
            VidyCrypto.decrypt("not base64!!!", seedA, "155")
        }
        assertThrows(IllegalArgumentException::class.java) {
            VidyCrypto.decrypt("", seedA, "155")
        }
    }

    @Test
    fun routes_and_hosts_match_vidy_embed_urls() {
        assertEquals(
            movieRoute,
            parseVidyRoute("https://vidy.st/movie/155?color=0278fd&overlay=true")
        )
        assertEquals(
            VidyRoute("tv", "73375", 2, 1),
            parseVidyRoute(
                "https://vidy.st/tv/73375/2/1?color=0278fd&episodeSelector=false&overlay=true"
            )
        )
        assertNull(parseVidyRoute("https://vidy.st/embed/abc"))
        assertNull(parseVidyRoute("https://vidy.st/tv/73375/2"))
        assertNull(parseVidyRoute("https://vidy.st/movie/notanumber"))
        assertTrue(VidyResolver.supports("https://vidy.st/movie/155"))
        assertTrue(VidyResolver.supports("https://www.vidy.st/tv/73375/2/1"))
        assertFalse(VidyResolver.supports("https://vidrock.to/movie/155"))
        assertFalse(VidyResolver.supports("https://example.com/movie/155"))
    }

    @Test
    fun metadata_parses_movie_and_tv_fields() {
        val movie =
            parseVidyMetadata(
                """
                {"id":155,"title":"The Dark Knight","original_title":"The Dark Knight",
                 "release_date":"2008-07-16","imdb_id":"tt0468569",
                 "translations":{"translations":[
                   {"iso_639_1":"de","data":{"title":"Der dunkle Ritter"}}
                 ]}}
                """.trimIndent(),
                "movie"
            )!!
        assertEquals("The Dark Knight", movie.title)
        assertEquals("The Dark Knight", movie.originalTitle)
        assertEquals("2008", movie.year)
        assertEquals("tt0468569", movie.imdbId)
        assertEquals("Der dunkle Ritter", movie.titleGerman)

        val tv =
            parseVidyMetadata(
                """
                {"id":73375,"name":"Tom Clancy's Jack Ryan",
                 "original_name":"Tom Clancy's Jack Ryan","first_air_date":"2018-08-30",
                 "imdb_id":null,"external_ids":{"imdb_id":"tt5057054"},
                 "translations":{"translations":[
                   {"iso_639_1":"de","data":{"name":"Jack Ryan"}}
                 ]}}
                """.trimIndent(),
                "tv"
            )!!
        assertEquals("Tom Clancy's Jack Ryan", tv.title)
        assertEquals("Tom Clancy's Jack Ryan", tv.originalTitle)
        assertEquals("2018", tv.year)
        assertEquals("tt5057054", tv.imdbId)
        assertEquals("Jack Ryan", tv.titleGerman)

        assertNull(parseVidyMetadata("", "movie"))
        assertNull(parseVidyMetadata("not json", "movie"))
        assertNull(parseVidyMetadata("""{"id":155}""", "movie"))
    }

    @Test
    fun server_list_keeps_all_eighteen_and_their_request_quirks() {
        assertEquals(18, VIDY_SERVERS.size)
        assertEquals(
            listOf(
                "Miami",
                "Boise",
                "Nashville",
                "Chicago",
                "Vegas",
                "Reno",
                "Oakland",
                "Seattle",
                "Phoenix",
                "Atlanta",
                "Portland",
                "Austin",
                "Dallas",
                "Munich",
                "Berlin",
                "Paris",
                "Delhi",
                "Cancun"
            ),
            VIDY_SERVERS.map { it.name }
        )
        val byName = VIDY_SERVERS.associateBy { it.name }
        assertTrue(byName.getValue("Nashville").useOriginalAltTitle)
        assertTrue(byName.getValue("Chicago").useOriginalAltTitle)
        assertEquals("English", byName.getValue("Austin").qualityFilter)
        assertEquals("German", byName.getValue("Munich").language)
        assertEquals("german", byName.getValue("Munich").languageParam)
        assertEquals("🇩🇪", byName.getValue("Munich").flag)
        assertTrue(byName.getValue("Berlin").useGermanAltTitle)
        assertEquals("French", byName.getValue("Paris").language)
        assertEquals("🇫🇷", byName.getValue("Paris").flag)
        assertEquals("Hindi", byName.getValue("Delhi").language)
        assertEquals("Hindi", byName.getValue("Delhi").qualityFilter)
        assertEquals("🇮🇳", byName.getValue("Delhi").flag)
        assertEquals("Spanish", byName.getValue("Cancun").language)
        assertEquals("🇲🇽", byName.getValue("Cancun").flag)
        assertEquals("🇺🇸", miami.flag)
    }

    @Test
    fun seed_and_metadata_urls_match_the_api() {
        assertEquals(
            "https://api.wecollege.net/seed?mediaId=155",
            vidySeedUrl("155").toString()
        )
        val meta = vidyMetadataUrl(movieRoute)
        assertEquals("db.wecollege.net", meta.host)
        assertEquals("/3/movie/155", meta.encodedPath)
        assertEquals("external_ids,translations", meta.queryParameter("append_to_response"))
        assertEquals("en", meta.queryParameter("language"))
        val tv = vidyMetadataUrl(VidyRoute("tv", "73375", 2, 1))
        assertEquals("/3/tv/73375", tv.encodedPath)
    }

    @Test
    fun source_url_carries_the_standard_params_and_omits_absent_ones() {
        val params = vidySourceParams(miami, movieMeta, movieRoute, "seed-1")
        assertEquals(
            listOf(
                "title",
                "mediaType",
                "year",
                "episodeId",
                "seasonId",
                "tmdbId",
                "imdbId",
                "seed"
            ),
            params.keys.toList()
        )
        assertEquals("The Dark Knight", params["title"])
        assertEquals("movie", params["mediaType"])
        assertEquals("2008", params["year"])
        assertEquals("1", params["episodeId"])
        assertEquals("1", params["seasonId"])
        assertEquals("155", params["tmdbId"])
        assertEquals("tt0468569", params["imdbId"])
        assertEquals("seed-1", params["seed"])
        assertFalse(params.containsKey("totalSeasons"))

        val url = vidySourcesUrl(miami, movieMeta, movieRoute, "seed-1")
        assertEquals("api.wecollege.net", url.host)
        assertEquals("/miami/sources", url.encodedPath)
        assertEquals("The Dark Knight", url.queryParameter("title"))
        assertNull(url.queryParameter("totalSeasons"))

        val tvMeta =
            VidyMetadata(
                title = "Tom Clancy's Jack Ryan",
                originalTitle = "Tom Clancy's Jack Ryan",
                year = "2018",
                imdbId = "tt5057054",
                titleGerman = ""
            )
        val tvUrl =
            vidySourcesUrl(miami, tvMeta, VidyRoute("tv", "73375", 2, 1), "seed-2")
        assertEquals("tv", tvUrl.queryParameter("mediaType"))
        assertEquals("2", tvUrl.queryParameter("seasonId"))
        assertEquals("1", tvUrl.queryParameter("episodeId"))
        assertEquals("73375", tvUrl.queryParameter("tmdbId"))
        assertEquals("Tom Clancy's Jack Ryan", tvUrl.queryParameter("title"))
    }

    @Test
    fun server_specific_params_control_alt_title_language_and_filters() {
        val byName = VIDY_SERVERS.associateBy { it.name }
        val differing =
            VidyMetadata(
                title = "English Title",
                originalTitle = "Original Title",
                year = "2008",
                imdbId = "tt1",
                titleGerman = "Der Titel"
            )

        assertEquals(
            "Original Title",
            vidySourceParams(byName.getValue("Nashville"), differing, movieRoute, "s")["altTitle"]
        )
        assertEquals(
            "Original Title",
            vidySourceParams(byName.getValue("Chicago"), differing, movieRoute, "s")["altTitle"]
        )
        val sameTitle = differing.copy(originalTitle = "English Title")
        assertNull(
            vidySourceParams(byName.getValue("Nashville"), sameTitle, movieRoute, "s")["altTitle"]
        )
        assertEquals(
            "Der Titel",
            vidySourceParams(byName.getValue("Berlin"), differing, movieRoute, "s")["altTitle"]
        )
        assertEquals(
            "german",
            vidySourceParams(byName.getValue("Munich"), differing, movieRoute, "s")["language"]
        )
        assertNull(
            vidySourceParams(byName.getValue("Miami"), differing, movieRoute, "s")["language"]
        )

        val austinPayload =
            VidyPayload(
                sources =
                    listOf(
                        VidySource("English", "https://cdn.example/en.m3u8"),
                        VidySource("Spanish", "https://cdn.example/es.m3u8")
                    )
            )
        assertEquals(
            listOf("https://cdn.example/en.m3u8"),
            vidyEmbeds(byName.getValue("Austin"), austinPayload, "Main 1").map { it.url }
        )
        val delhiPayload =
            VidyPayload(
                sources =
                    listOf(
                        VidySource("Hindi", "https://cdn.example/hi.m3u8"),
                        VidySource("English", "https://cdn.example/en.m3u8")
                    )
            )
        assertEquals(
            listOf("https://cdn.example/hi.m3u8"),
            vidyEmbeds(byName.getValue("Delhi"), delhiPayload, "Main 1").map { it.url }
        )
    }

    @Test
    fun master_playlist_response_exposes_master_and_discrete_qualities_with_cdn_referer() {
        val payload =
            parseVidyPayload(resource("vidy_miami_a.plaintext.json"))!!

        val embeds = vidyEmbeds(miami, payload, "Main 1")

        assertEquals(5, embeds.size)
        val master = embeds.first()
        assertEquals(payload.playlist, master.url)
        assertEquals("Main 1 · Miami", master.provider)
        assertEquals("Miami", master.server)
        assertEquals("English", master.language)
        assertEquals("🇺🇸", master.flag)
        assertEquals(mapOf("Referer" to "https://www.vidy.st/"), master.headers)
        assertTrue(master.quality.isEmpty())
        assertEquals(listOf("1080p", "720p", "480p", "4K"), master.qualities.map { it.label })
        assertEquals(payload.sources.map { it.url }, master.qualities.map { it.url })
        assertEquals(listOf(1080, 720, 480, 2160), master.qualities.map { it.height })

        val discrete = embeds.drop(1)
        assertEquals(listOf("1080p", "720p", "480p", "4K"), discrete.map { it.quality })
        assertEquals(payload.sources.map { it.url }, discrete.map { it.url })
        assertEquals(
            listOf(
                "Main 1 · Miami · 1080p",
                "Main 1 · Miami · 720p",
                "Main 1 · Miami · 480p",
                "Main 1 · Miami · 4K"
            ),
            discrete.map { it.provider }
        )
        assertTrue(
            discrete.all {
                it.server == "Miami" &&
                    it.language == "English" &&
                    it.flag == "🇺🇸" &&
                    it.headers["Referer"] == "https://www.vidy.st/"
            }
        )
        assertTrue(discrete.all { it.qualities == master.qualities })
        val request = StreamHealthCheck().request(master.url, master.headers)
        assertEquals("https://www.vidy.st/", request.header("Referer"))
    }

    @Test
    fun second_miami_fixture_keeps_its_own_playlist_and_quality_urls() {
        val payload =
            parseVidyPayload(resource("vidy_miami_b.plaintext.json"))!!

        val embeds = vidyEmbeds(miami, payload, "Main 1")

        assertEquals(5, embeds.size)
        assertEquals(payload.playlist, embeds.first().url)
        assertEquals(payload.sources.map { it.url }, embeds.first().qualities.map { it.url })
        assertEquals(payload.sources.map { it.url }, embeds.drop(1).map { it.url })
        assertEquals(listOf("1080p", "720p", "480p", "4K"), embeds.drop(1).map { it.quality })
    }

    @Test
    fun discrete_quality_response_maps_every_resolution_with_selectable_urls() {
        val payload =
            VidyPayload(
                sources =
                    listOf(
                        VidySource("1080p", "https://cdn.example/1080.m3u8"),
                        VidySource("720p", "https://cdn.example/720.m3u8"),
                        VidySource("480p", "https://cdn.example/480.m3u8"),
                        VidySource("2160p", "https://cdn.example/2160.m3u8")
                    )
            )
        val boise = VIDY_SERVERS.first { it.name == "Boise" }

        val embeds = vidyEmbeds(boise, payload, "Main 1")

        assertEquals(4, embeds.size)
        assertEquals(listOf("1080p", "720p", "480p", "4K"), embeds.map { it.quality })
        assertEquals(
            listOf(
                "https://cdn.example/1080.m3u8",
                "https://cdn.example/720.m3u8",
                "https://cdn.example/480.m3u8",
                "https://cdn.example/2160.m3u8"
            ),
            embeds.map { it.url }
        )
        assertEquals(
            listOf(
                "Main 1 · Boise · 1080p",
                "Main 1 · Boise · 720p",
                "Main 1 · Boise · 480p",
                "Main 1 · Boise · 4K"
            ),
            embeds.map { it.provider }
        )
        assertTrue(embeds.all { it.server == "Boise" })
        assertTrue(embeds.all { it.language == "English" && it.flag == "🇺🇸" })
        assertTrue(embeds.all { it.headers["Referer"] == "https://www.vidy.st/" })
        assertEquals(
            listOf("1080p", "720p", "480p", "4K"),
            embeds.first().qualities.map {
                it.label
            }
        )
        assertEquals(listOf(1080, 720, 480, 2160), embeds.first().qualities.map { it.height })
        assertEquals(embeds.map { it.url }, embeds.first().qualities.map { it.url })
    }

    @Test
    fun dash_and_auto_sources_are_preserved_as_urls() {
        val nashville = VIDY_SERVERS.first { it.name == "Nashville" }
        val dash =
            VidyPayload(
                sources =
                    listOf(
                        VidySource("Auto", "https://cdn.example/master.mpd?s=1")
                    )
            )
        val dashEmbed = vidyEmbeds(nashville, dash, "Main 1").single()
        assertEquals("https://cdn.example/master.mpd?s=1", dashEmbed.url)
        assertEquals("Auto", dashEmbed.quality)
        assertEquals("Main 1 · Nashville · Auto", dashEmbed.provider)
        assertEquals("Auto", dashEmbed.qualities.single().label)

        val seattle = VIDY_SERVERS.first { it.name == "Seattle" }
        val hls =
            VidyPayload(
                sources = listOf(VidySource("Auto HLS", "https://cdn.example/master.m3u8?s=1"))
            )
        val hlsEmbed = vidyEmbeds(seattle, hls, "Main 1").single()
        assertEquals("Auto HLS", hlsEmbed.quality)
        assertEquals(0, hlsEmbed.qualities.single().height)
        assertEquals("Main 1 · Seattle · Auto HLS", hlsEmbed.provider)
    }

    @Test
    fun empty_payloads_and_duplicate_quality_labels_are_handled() {
        assertTrue(vidyEmbeds(miami, VidyPayload(), "Main 1").isEmpty())
        assertTrue(
            vidyEmbeds(
                miami,
                VidyPayload(playlist = "not-a-url", sources = listOf(VidySource("1080p", ""))),
                "Main 1"
            )
                .isEmpty()
        )
        val duplicate =
            vidyEmbeds(
                miami,
                VidyPayload(
                    sources =
                        listOf(
                            VidySource("1080p", "https://cdn.example/a.m3u8"),
                            VidySource("1080p", "https://cdn.example/b.m3u8")
                        )
                ),
                "Main 1"
            )
        assertEquals(listOf("1080p", "1080p (2)"), duplicate.map { it.quality })
        assertEquals(2, duplicate.map { it.sourceId }.distinct().size)
    }

    @Test
    fun http_flow_uses_headers_and_skips_failed_servers() = runBlocking {
        val requests =
            Collections.synchronizedList(
                mutableListOf<Pair<HttpUrl, Map<String, String>>>()
            )
        val cipherA = resource("vidy_miami_a.ciphertext.txt").trim()
        val plainA = resource("vidy_miami_a.plaintext.json")

        val result =
            resolveVidy(
                embedUrl = "https://vidy.st/movie/155",
                label = "Main 1",
                fetch = { url, headers ->
                    requests += url to headers
                    when {
                        url.host == "db.wecollege.net" ->
                            ProviderResponse(200, movieMetadataJson)

                        url.host == "api.wecollege.net" && url.encodedPath == "/seed" ->
                            ProviderResponse(
                                200,
                                """{"seed":"$seedA","ttlMs":30000}"""
                            )

                        url.encodedPath == "/miami/sources" ->
                            if (url.queryParameter("seed") == seedA) {
                                ProviderResponse(200, cipherA)
                            } else {
                                ProviderResponse(404, "")
                            }

                        url.encodedPath == "/boise/sources" ->
                            ProviderResponse(500, """{"error":"failed"}""")

                        url.encodedPath == "/nashville/sources" ->
                            ProviderResponse(200, """{"error":"STREAMCRYPTO_SEED_INVALID"}""")

                        else -> ProviderResponse(404, "")
                    }
                },
                seedStore = VidySeedStore(),
                now = { 0L }
            )

        assertTrue(result.isNotEmpty())
        assertEquals(5, result.size)
        assertTrue(result.all { it.provider.startsWith("Main 1 · Miami") })
        val payloadA = parseVidyPayload(plainA)!!
        assertEquals(payloadA.playlist, result.first().url)
        assertEquals(payloadA.sources.map { it.url }, result.drop(1).map { it.url })
        val metadataRequest = requests.single { it.first.host == "db.wecollege.net" }
        assertEquals("https://www.vidy.st/", metadataRequest.second["Referer"])
        assertEquals("en-US,en;q=0.9", metadataRequest.second["Accept-Language"])
        val seedRequest = requests.single { it.first.encodedPath == "/seed" }
        assertEquals("155", seedRequest.first.queryParameter("mediaId"))
        assertEquals(
            listOf("/3/movie/155"),
            requests.map { it.first.encodedPath }.filter { it.startsWith("/3/") }
        )
        val miamiRequests = requests.filter { it.first.encodedPath == "/miami/sources" }
        assertEquals(1, miamiRequests.size)
        assertEquals("https://www.vidy.st/", miamiRequests.single().second["Referer"])
    }

    @Test
    fun a_401_refreshes_the_seed_once_and_retries_only_failed_servers() = runBlocking {
        val cipherA = resource("vidy_miami_a.ciphertext.txt").trim()
        val cipherB = resource("vidy_miami_b.ciphertext.txt").trim()
        val plainA = parseVidyPayload(resource("vidy_miami_a.plaintext.json"))!!
        val plainB = parseVidyPayload(resource("vidy_miami_b.plaintext.json"))!!
        val seedCalls = AtomicInteger(0)
        val requests = Collections.synchronizedList(mutableListOf<HttpUrl>())

        val result =
            resolveVidy(
                embedUrl = "https://vidy.st/movie/155",
                label = "Main 1",
                fetch = { url, _ ->
                    requests += url
                    when {
                        url.host == "db.wecollege.net" ->
                            ProviderResponse(200, movieMetadataJson)

                        url.host == "api.wecollege.net" && url.encodedPath == "/seed" -> {
                            val call = seedCalls.incrementAndGet()
                            ProviderResponse(
                                200,
                                if (call == 1) {
                                    """{"seed":"$seedA","ttlMs":30000}"""
                                } else {
                                    """{"seed":"$seedB","ttlMs":30000}"""
                                }
                            )
                        }

                        url.encodedPath == "/miami/sources" -> {
                            when (url.queryParameter("seed")) {
                                seedA -> ProviderResponse(
                                    401,
                                    """{"error":"STREAMCRYPTO_SEED_INVALID"}"""
                                )

                                seedB -> ProviderResponse(200, cipherB)

                                else -> ProviderResponse(404, "")
                            }
                        }

                        url.encodedPath == "/boise/sources" ->
                            if (url.queryParameter("seed") == seedA) {
                                ProviderResponse(200, cipherA)
                            } else {
                                ProviderResponse(404, "")
                            }

                        else -> ProviderResponse(404, "")
                    }
                },
                seedStore = VidySeedStore(),
                now = { 0L }
            )

        val qualityLabels = listOf("1080p", "720p", "480p", "4K")
        assertEquals(
            listOf("Main 1 · Miami") +
                qualityLabels.map { "Main 1 · Miami · $it" } +
                listOf("Main 1 · Boise") +
                qualityLabels.map { "Main 1 · Boise · $it" },
            result.map { it.provider }
        )
        assertEquals(plainB.playlist, result.first().url)
        assertEquals(plainB.sources.map { it.url }, result.drop(1).take(4).map { it.url })
        assertEquals(
            plainA.playlist,
            result.first { it.provider == "Main 1 · Boise" }.url
        )
        assertEquals(2, seedCalls.get())
        assertEquals(
            listOf(seedA, seedB),
            requests.filter { it.encodedPath == "/miami/sources" }.map { it.queryParameter("seed") }
        )
        assertEquals(
            listOf(seedA),
            requests.filter { it.encodedPath == "/boise/sources" }.map { it.queryParameter("seed") }
        )
        assertEquals(
            1,
            requests.count { it.encodedPath == "/vegas/sources" }
        )
    }

    @Test
    fun a_persistent_401_makes_one_refresh_attempt_and_returns_empty() = runBlocking {
        val seedCalls = AtomicInteger(0)
        val sourceRequests = Collections.synchronizedList(mutableListOf<HttpUrl>())

        val result =
            resolveVidy(
                embedUrl = "https://vidy.st/movie/155",
                label = "Main 1",
                fetch = { url, _ ->
                    when {
                        url.host == "db.wecollege.net" -> ProviderResponse(200, movieMetadataJson)

                        url.encodedPath == "/seed" -> {
                            val call = seedCalls.incrementAndGet()
                            ProviderResponse(
                                200,
                                """{"seed":"seed-$call","ttlMs":30000}"""
                            )
                        }

                        else -> {
                            sourceRequests += url
                            ProviderResponse(401, """{"error":"STREAMCRYPTO_SEED_INVALID"}""")
                        }
                    }
                },
                seedStore = VidySeedStore(),
                now = { 0L }
            )

        assertTrue(result.isEmpty())
        assertEquals(2, seedCalls.get())
        assertEquals(18 + 18, sourceRequests.size)
    }

    @Test
    fun failed_metadata_seed_or_empty_sources_short_circuit() = runBlocking {
        val failMetadata =
            resolveVidy(
                embedUrl = "https://vidy.st/movie/155",
                label = "Main 1",
                fetch = { _, _ -> ProviderResponse(500, "bad") },
                seedStore = VidySeedStore(),
                now = { 0L }
            )
        assertTrue(failMetadata.isEmpty())

        val seedFail =
            resolveVidy(
                embedUrl = "https://vidy.st/movie/155",
                label = "Main 1",
                fetch = { url, _ ->
                    if (url.host == "db.wecollege.net") {
                        ProviderResponse(200, movieMetadataJson)
                    } else {
                        ProviderResponse(503, "")
                    }
                },
                seedStore = VidySeedStore(),
                now = { 0L }
            )
        assertTrue(seedFail.isEmpty())

        val sourcesEmpty =
            resolveVidy(
                embedUrl = "https://vidy.st/movie/155",
                label = "Main 1",
                fetch = { url, _ ->
                    when {
                        url.host == "db.wecollege.net" -> ProviderResponse(200, movieMetadataJson)

                        url.encodedPath == "/seed" ->
                            ProviderResponse(200, """{"seed":"seed-empty","ttlMs":30000}""")

                        else -> ProviderResponse(200, "")
                    }
                },
                seedStore = VidySeedStore(),
                now = { 0L }
            )
        assertTrue(sourcesEmpty.isEmpty())
    }

    @Test
    fun seed_store_expires_five_seconds_before_ttl() {
        val store = VidySeedStore(clock = { 1_000L })
        assertNull(store.get("155", 1_000L))
        store.put("155", "seed", 30_000L)
        assertEquals("seed", store.get("155", 25_999L))
        assertNull(store.get("155", 26_000L))
        store.remove("155")
        assertNull(store.get("155", 1_000L))

        assertEquals("s", parseVidySeed("""{"seed":"s","ttlMs":5000}""")!!.seed)
        assertEquals(30_000L, parseVidySeed("""{"seed":"s"}""")!!.ttlMs)
        assertNull(parseVidySeed("""{"seed":"","ttlMs":1}"""))
        assertNull(parseVidySeed("not json"))
    }
}
