package cx.miruro.app

import cx.miruro.app.data.embed.DirectProviders
import cx.miruro.app.data.embed.PlaybackRequest
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import cx.miruro.app.data.embed.SourceStream
import cx.miruro.app.data.embed.VIDY_SERVERS
import cx.miruro.app.data.embed.VidyPayload
import cx.miruro.app.data.embed.VidySource
import cx.miruro.app.data.embed.VidzeeRoute
import cx.miruro.app.data.embed.VidzeeStreamData
import cx.miruro.app.data.embed.initialEmbedOptions
import cx.miruro.app.data.embed.streamMirrorSources
import cx.miruro.app.data.embed.vidyEmbeds
import cx.miruro.app.data.embed.vidzeeEmbed
import cx.miruro.app.data.embed.vidzeeServers
import cx.miruro.app.data.embed.vidzeeStreamUrl
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Direct-provider host matching, dispatch fallbacks and source identity plumbing. */
class DirectProvidersTest {

    @Test
    fun host_matching_routes_direct_providers_and_leaves_unknown_hosts_to_webview() {
        assertEquals("vidrock", DirectProviders.providerFor("https://vidrock.to/movie/155")?.name)
        assertEquals("vidrock", DirectProviders.providerFor("https://vidrock.net/tv/1/1/1")?.name)
        assertEquals("vidy", DirectProviders.providerFor("https://vidy.st/movie/155")?.name)
        assertEquals(
            "vidy",
            DirectProviders.providerFor("https://www.vidy.st/tv/73375/2/1")?.name
        )
        assertEquals(
            "vidzee",
            DirectProviders.providerFor("https://player.vidzee.wtf/embed/movie/155")?.name
        )
        assertNull(DirectProviders.providerFor("https://viduki.net/1/movie/155"))
        assertNull(DirectProviders.providerFor("https://example.com/embed/movie/155"))
        assertTrue(DirectProviders.supports("https://vidy.st/tv/73375/2/1"))
        assertTrue(DirectProviders.supports("https://player.vidzee.wtf/embed/tv/73375/2/1"))
        assertFalse(DirectProviders.supports("https://viduki.net/1/tv/1/2/1"))
    }

    @Test
    fun an_unsupported_host_resolves_nothing_through_the_direct_registry() = runBlocking {
        assertTrue(
            DirectProviders.resolve("https://viduki.net/1/movie/155", "Main 2").isEmpty()
        )
    }

    @Test
    fun vidy_quality_sources_survive_identity_cache_and_source_sheet() {
        val miami = VIDY_SERVERS.first { it.name == "Miami" }
        val embeds =
            vidyEmbeds(
                miami,
                VidyPayload(
                    sources =
                        listOf(
                            VidySource("1080p", "https://cdn.example/1080.m3u8"),
                            VidySource("720p", "https://cdn.example/720.m3u8")
                        )
                ),
                "Main 1"
            )
        assertEquals(2, embeds.map { it.sourceId }.distinct().size)

        val file =
            File(Files.createTempDirectory("providers").toFile(), "resolved-playback.json")
        ResolvedPlaybackCache.attach(file)
        val key = ResolvedPlaybackCache.Key("155", "MOVIE", 1, 1)
        val sources =
            embeds.map {
                SourceStream(
                    label = it.provider,
                    stream = it,
                    origin = "https://vidy.st/movie/155"
                )
            }
        ResolvedPlaybackCache.put(
            key,
            ResolvedPlaybackCache.Hit(
                sources = sources,
                caption = "Movie",
                untried = emptyList()
            )
        )
        ResolvedPlaybackCache.attach(file)
        val hit = ResolvedPlaybackCache.get(key)!!
        assertEquals(2, hit.sources.size)
        assertEquals(embeds.map { it.sourceId }, hit.sources.map { it.stream.sourceId })

        val options =
            initialEmbedOptions(
                PlaybackRequest(
                    stream = hit.sources.first().stream,
                    title = "The Dark Knight",
                    caption = "Movie",
                    mediaId = "155",
                    kind = "MOVIE",
                    poster = null,
                    season = 1,
                    episode = 1,
                    sources = hit.sources
                )
            )
        assertEquals(2, options.size)
        assertEquals(2, options.map { it.sourceId }.distinct().size)
        assertEquals(
            setOf("https://cdn.example/1080.m3u8", "https://cdn.example/720.m3u8"),
            options.flatMap { option -> option.stream.qualities.map { it.url } }.toSet()
        )
    }

    @Test
    fun vidzee_server_variants_keep_distinct_source_identities() {
        val servers = vidzeeServers(listOf("Hindi")).associateBy { it.id }
        val v4 = vidzeeEmbed(
            servers.getValue("v4:Hindi"),
            VidzeeStreamData("https://cdn.example/v4.m3u8", "Hindi", emptyMap()),
            "Main 6"
        )
        val v6 = vidzeeEmbed(
            servers.getValue("v6:Hindi"),
            VidzeeStreamData("https://cdn.example/v6.m3u8", "Hindi", emptyMap()),
            "Main 6"
        )
        assertTrue(v4.sourceId != v6.sourceId)
        assertEquals("v4:Hindi", v4.server)
        assertEquals("v6:Hindi", v6.server)
    }

    @Test
    fun shared_flow_dedupes_duplicate_vidy_sources_and_drops_unhealthy_ones() = runBlocking {
        val healthy =
            vidyEmbeds(
                VIDY_SERVERS.first { it.name == "Miami" },
                VidyPayload(
                    sources = listOf(VidySource("1080p", "https://cdn.example/1080.m3u8"))
                ),
                "Main 1"
            ).single()
        val duplicate = healthy.copy()
        val dead =
            ResolvedEmbed(
                url = "https://cdn.example/dead.m3u8",
                headers = emptyMap(),
                provider = "Main 1 · Miami · 720p"
            )
        val emitted = mutableListOf<String>()

        val result =
            streamMirrorSources(
                direct = true,
                fetchDirect = { listOf(healthy, duplicate, dead) },
                fetchWeb = { emptyList() },
                inspect = { candidates, emit ->
                    candidates
                        .filter { it.url != dead.url }
                        .also { healthyStreams -> healthyStreams.forEach { emit(it) } }
                },
                onSource = { emitted += it.sourceId }
            )

        assertEquals(1, result.size)
        assertEquals(1, emitted.size)
        assertEquals(healthy.sourceId, result.single().sourceId)
    }

    @Test
    fun vidzee_request_shape_has_no_encrypted_variant_parameter() {
        val url = vidzeeStreamUrl(VidzeeRoute("movie", "155"), "peak")
        assertNull(url.queryParameter("e"))
        assertEquals("peak", url.queryParameter("s"))
    }
}
