package cx.miruro.app

import cx.miruro.app.data.embed.StreamHealthCheck
import cx.miruro.app.data.embed.VidrockResolver
import cx.miruro.app.data.embed.VidrockStream
import cx.miruro.app.data.embed.directEmbed
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

/** Direct vidrock streams carry the final page origin, and the health request forwards it. */
class VidrockRefererTest {

    @Test
    fun a_direct_stream_carries_the_page_origin_as_referer() {
        val stream =
            VidrockStream(
                server = "Nova",
                language = "English",
                type = "hls",
                url = "https://cdn2.ngcloud.app/tv/index.m3u8",
                referer = "https://vidrock.to/"
            )

        val embed = directEmbed(stream, "VidRock")

        assertEquals(mapOf("Referer" to "https://vidrock.to/"), embed.headers)
        assertEquals("VidRock · Nova", embed.provider)
        assertEquals("https://cdn2.ngcloud.app/tv/index.m3u8", embed.url)
    }

    @Test
    fun the_health_request_forwards_the_referer() {
        val request =
            StreamHealthCheck().request(
                "https://cdn2.ngcloud.app/tv/index.m3u8",
                mapOf("Referer" to "https://vidrock.to/")
            )

        assertEquals("https://vidrock.to/", request.header("Referer"))
        assertEquals("bytes=0-2047", request.header("Range"))
    }

    @Test
    fun the_page_origin_is_the_final_host_with_a_trailing_slash() {
        assertEquals(
            "https://vidrock.to/",
            VidrockResolver.pageOrigin("https://vidrock.to/tv/303745/1/2".toHttpUrl())
        )
        assertEquals(
            "https://vidrock.net/",
            VidrockResolver.pageOrigin("https://vidrock.net/movie/155".toHttpUrl())
        )
    }
}
