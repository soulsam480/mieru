package cx.miruro.app

import cx.miruro.app.data.embed.PlaylistDocument
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.keepTopLevelPlaylists
import cx.miruro.app.data.embed.referencedPlaylistUrls
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Master and variant playlist classification for WebView collection. */
class EmbedPlaylistClassifierTest {

    private fun playlist(url: String, server: String = "") = ResolvedEmbed(
        url = url,
        headers = emptyMap(),
        provider = if (server.isBlank()) "Provider" else "Provider · $server",
        server = server
    )

    private fun document(body: String, finalUrl: String) = PlaylistDocument(body, finalUrl)

    private fun mediaPlaylist() = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\nseg.ts\n"

    private val masterRelative =
        """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
        720p/index.m3u8
        """
            .trimIndent()

    private val masterRootAndParent =
        """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
        /root/1080.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
        ../720.m3u8
        """
            .trimIndent()

    private val masterAtTv =
        """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
        1080/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
        /abs/720.m3u8
        """
            .trimIndent()

    @Test
    fun redirected_master_resolves_relative_variants_against_final_response_url() = runBlocking {
        val masterUrl = "https://host.example/master.m3u8"
        val finalMasterUrl = "https://cdn.example/path/master.m3u8"
        val variantUrl = "https://cdn.example/path/720p/index.m3u8"
        val master = playlist(masterUrl, server = "Nova")
        val variant = playlist(variantUrl, server = "Nova")
        val docs =
            mapOf(
                masterUrl to document(masterRelative, finalMasterUrl),
                variantUrl to document(mediaPlaylist(), variantUrl)
            )

        val result = keepTopLevelPlaylists(listOf(master, variant)) { docs[it.url] }

        assertEquals(listOf(masterUrl), result.map { it.url })
        assertTrue(
            "relative variant must resolve against the redirected base",
            referencedPlaylistUrls(masterRelative, finalMasterUrl).contains(variantUrl)
        )
        assertTrue(
            "the old unredirected base must not produce the matched variant URL",
            !referencedPlaylistUrls(masterRelative, masterUrl).contains(variantUrl)
        )
    }

    @Test
    fun root_relative_and_parent_relative_variants_are_filtered() = runBlocking {
        val masterUrl = "https://cdn.example/path/sub/master.m3u8"
        val rootVariant = playlist("https://cdn.example/root/1080.m3u8")
        val parentVariant = playlist("https://cdn.example/path/720.m3u8")
        val master = playlist(masterUrl, server = "Nova")
        val docs =
            mapOf(
                masterUrl to document(masterRootAndParent, masterUrl),
                rootVariant.url to document(mediaPlaylist(), rootVariant.url),
                parentVariant.url to document(mediaPlaylist(), parentVariant.url)
            )

        val result =
            keepTopLevelPlaylists(listOf(master, rootVariant, parentVariant)) { docs[it.url] }

        assertEquals(listOf(masterUrl), result.map { it.url })
    }

    @Test
    fun master_then_variant_requests_keep_only_the_master_source() = runBlocking {
        val masterUrl = "https://cdn.example/tv/master.m3u8"
        val collected =
            listOf(
                playlist(masterUrl, server = "Nova"),
                playlist("https://cdn.example/tv/1080/index.m3u8", server = "Nova"),
                playlist("https://cdn.example/abs/720.m3u8", server = "Nova")
            )
        val docs =
            collected.associate { source ->
                source.url to
                    document(
                        if (source.url == masterUrl) masterAtTv else mediaPlaylist(),
                        source.url
                    )
            }

        val result = keepTopLevelPlaylists(collected) { docs[it.url] }

        assertEquals(listOf(masterUrl), result.map { it.url })
        assertEquals(listOf("Nova"), result.map { it.server })
    }

    @Test
    fun two_top_level_media_playlists_are_both_kept() = runBlocking {
        val first = playlist("https://cdn.example/a/index.m3u8")
        val second = playlist("https://cdn.example/b/index.m3u8")
        val docs =
            mapOf(
                first.url to document(mediaPlaylist(), first.url),
                second.url to document(mediaPlaylist(), second.url)
            )

        val result = keepTopLevelPlaylists(listOf(first, second)) { docs[it.url] }

        assertEquals(listOf(first, second), result)
    }

    @Test
    fun a_master_and_a_separate_top_level_playlist_are_both_kept() = runBlocking {
        val masterSource = playlist("https://cdn.example/master.m3u8")
        val variant = playlist("https://cdn.example/720p/index.m3u8")
        val separate = playlist("https://cdn.example/other.m3u8")
        val docs =
            mapOf(
                masterSource.url to document(masterRelative, masterSource.url),
                variant.url to document(mediaPlaylist(), variant.url),
                separate.url to document(mediaPlaylist(), separate.url)
            )

        val result =
            keepTopLevelPlaylists(listOf(masterSource, variant, separate)) { docs[it.url] }

        assertEquals(listOf(masterSource, separate), result)
    }

    @Test
    fun multiple_masters_union_their_referenced_variants() = runBlocking {
        val masterA = playlist("https://cdn.example/a/master.m3u8")
        val variantA = playlist("https://cdn.example/a/720p/index.m3u8")
        val masterB = playlist("https://cdn.example/b/master.m3u8")
        val variantB = playlist("https://cdn.example/b/720p/index.m3u8")
        val docs =
            mapOf(
                masterA.url to document(masterRelative, masterA.url),
                variantA.url to document(mediaPlaylist(), variantA.url),
                masterB.url to document(masterRelative, masterB.url),
                variantB.url to document(mediaPlaylist(), variantB.url)
            )

        val result =
            keepTopLevelPlaylists(listOf(masterA, variantA, masterB, variantB)) { docs[it.url] }

        assertEquals(listOf(masterA, masterB), result)
    }

    @Test
    fun media_and_iframe_uri_references_are_filtered() = runBlocking {
        val masterUrl = "https://cdn.example/master.m3u8"
        val masterBody =
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
            video/720.m3u8
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="English",URI="audio/en.m3u8"
            #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=100000,URI="iframe/index.m3u8"
            """
                .trimIndent()
        val master = playlist(masterUrl)
        val video = playlist("https://cdn.example/video/720.m3u8")
        val audio = playlist("https://cdn.example/audio/en.m3u8")
        val iframe = playlist("https://cdn.example/iframe/index.m3u8")
        val docs =
            mapOf(
                masterUrl to document(masterBody, masterUrl),
                video.url to document(mediaPlaylist(), video.url),
                audio.url to document(mediaPlaylist(), audio.url),
                iframe.url to document(mediaPlaylist(), iframe.url)
            )

        val result = keepTopLevelPlaylists(listOf(master, video, audio, iframe)) { docs[it.url] }

        assertEquals(listOf(masterUrl), result.map { it.url })
        assertTrue(referencedPlaylistUrls(masterBody, masterUrl).contains(audio.url))
        assertTrue(referencedPlaylistUrls(masterBody, masterUrl).contains(iframe.url))
    }

    @Test
    fun failed_body_fetch_keeps_only_the_first_candidate() = runBlocking {
        val first = playlist("https://cdn.example/a/master.m3u8")
        val second = playlist("https://cdn.example/a/720p/index.m3u8")

        val result = keepTopLevelPlaylists(listOf(first, second)) { null }

        assertEquals(listOf(first), result)
    }

    @Test
    fun thrown_body_fetch_is_caught_and_keeps_only_the_first_candidate() = runBlocking {
        val first = playlist("https://cdn.example/a/master.m3u8")
        val second = playlist("https://cdn.example/a/720p/index.m3u8")

        val result =
            keepTopLevelPlaylists(listOf(first, second)) {
                error("network failed")
            }

        assertEquals(listOf(first), result)
    }

    @Test
    fun all_referenced_playlists_fall_back_to_first_not_all() = runBlocking {
        val first = playlist("https://cdn.example/a.m3u8")
        val second = playlist("https://cdn.example/b.m3u8")
        val selfAndSecond =
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
            https://cdn.example/a.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=640x360
            https://cdn.example/b.m3u8
            """
                .trimIndent()
        val docs =
            mapOf(
                first.url to document(selfAndSecond, first.url),
                second.url to document(mediaPlaylist(), second.url)
            )

        val result = keepTopLevelPlaylists(listOf(first, second)) { docs[it.url] }

        assertEquals(listOf(first), result)
    }

    @Test
    fun non_hls_mp4_candidates_are_not_fetched_and_are_kept() = runBlocking {
        val first = playlist("https://cdn.example/a.mp4")
        val second = playlist("https://cdn.example/b.mp4")
        var fetches = 0

        val result =
            keepTopLevelPlaylists(listOf(first, second)) {
                fetches += 1
                document(mediaPlaylist(), it.url)
            }

        assertEquals(listOf(first, second), result)
        assertEquals(0, fetches)
    }

    @Test
    fun mp4_source_beside_a_classified_master_is_kept_without_a_body_fetch() = runBlocking {
        val master = playlist("https://cdn.example/master.m3u8")
        val variant = playlist("https://cdn.example/720p/index.m3u8")
        val mp4 = playlist("https://cdn.example/fallback.mp4")
        val docs =
            mapOf(
                master.url to document(masterRelative, master.url),
                variant.url to document(mediaPlaylist(), variant.url)
            )
        val fetched = mutableListOf<String>()

        val result =
            keepTopLevelPlaylists(listOf(master, variant, mp4)) { source ->
                fetched += source.url
                docs[source.url]
            }

        assertEquals(listOf(master, mp4), result)
        assertTrue("mp4 must not be fetched for classification", mp4.url !in fetched)
    }
}
