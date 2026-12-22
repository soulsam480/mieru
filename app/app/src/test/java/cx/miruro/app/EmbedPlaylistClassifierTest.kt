package cx.miruro.app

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

    private val master =
        """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
        1080/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
        /abs/720.m3u8
        """
            .trimIndent()

    private fun mediaPlaylist() = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\nseg.ts\n"

    @Test
    fun master_then_variant_requests_keep_only_the_master_source() = runBlocking {
        val masterUrl = "https://cdn.example/tv/master.m3u8"
        val collected =
            listOf(
                playlist(masterUrl, server = "Nova"),
                playlist("https://cdn.example/tv/1080/index.m3u8", server = "Nova"),
                playlist("https://cdn.example/abs/720.m3u8", server = "Nova")
            )

        val result =
            keepTopLevelPlaylists(collected) { candidate ->
                if (candidate.url == masterUrl) master else mediaPlaylist()
            }

        assertEquals(listOf(masterUrl), result.map { it.url })
        assertEquals(listOf("Nova"), result.map { it.server })
        assertTrue(
            referencedPlaylistUrls(master, masterUrl).containsAll(
                listOf(
                    "https://cdn.example/tv/1080/index.m3u8",
                    "https://cdn.example/abs/720.m3u8"
                )
            )
        )
    }

    @Test
    fun two_top_level_media_playlists_are_both_kept() = runBlocking {
        val first = playlist("https://cdn.example/a/index.m3u8")
        val second = playlist("https://cdn.example/b/index.m3u8")

        val result = keepTopLevelPlaylists(listOf(first, second)) { mediaPlaylist() }

        assertEquals(listOf(first, second), result)
    }

    @Test
    fun a_master_and_a_separate_top_level_playlist_are_both_kept() = runBlocking {
        val masterSource = playlist("https://cdn.example/master.m3u8")
        val variant = playlist("https://cdn.example/1080/index.m3u8")
        val separate = playlist("https://cdn.example/other.m3u8")
        val bodies =
            mapOf(
                masterSource.url to master,
                variant.url to mediaPlaylist(),
                separate.url to mediaPlaylist()
            )

        val result = keepTopLevelPlaylists(listOf(masterSource, variant, separate)) { candidate ->
            bodies[candidate.url]
        }

        assertEquals(listOf(masterSource, separate), result)
    }

    @Test
    fun failed_body_fetches_keep_the_collected_playlists() = runBlocking {
        val first = playlist("https://cdn.example/a/index.m3u8")
        val second = playlist("https://cdn.example/b/index.m3u8")

        val result = keepTopLevelPlaylists(listOf(first, second)) { null }

        assertEquals(listOf(first, second), result)
    }
}
