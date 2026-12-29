package cx.miruro.app

import androidx.media3.common.MimeTypes
import cx.miruro.app.data.embed.METADATA_PROBE_BYTES
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.StreamProbe
import cx.miruro.app.data.embed.StreamQuality
import cx.miruro.app.data.embed.asStream
import cx.miruro.app.data.embed.inspectEmbed
import cx.miruro.app.data.embed.mimeHintFor
import cx.miruro.app.data.embed.parseHlsQualities
import cx.miruro.app.data.embed.parseHlsVariants
import cx.miruro.app.data.embed.parseJsonQualities
import cx.miruro.app.data.embed.qualityBitrateLabel
import cx.miruro.app.data.embed.qualityDisplay
import cx.miruro.app.data.embed.qualityLabel
import cx.miruro.app.data.embed.qualityTier
import cx.miruro.app.data.embed.readBoundedText
import cx.miruro.app.data.embed.sourceSupportingText
import cx.miruro.app.ui.player.MediaSources
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** HLS master variants, JSON quality lists and display labels, without Android or network. */
class StreamQualityTest {

    private val masterPlaylist =
        """
        #EXTM3U
        #EXT-X-VERSION:3
        #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,CODECS="avc1.4d401f,mp4a.40.2"
        1080/index.m3u8
        #EXT-X-STREAM-INF:RESOLUTION=1280x720,BANDWIDTH=2500000
        /abs/720.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360
        //cdn2.example/360.m3u8
        """
            .trimIndent()

    private fun candidate(url: String = "https://cdn.example/master.m3u8") = ResolvedEmbed(
        url = url,
        headers = mapOf("Referer" to "https://vidrock.to/"),
        provider = "Main 5 · Nova",
        server = "Nova"
    )

    @Test
    fun hls_master_variants_parse_and_resolve_relative_uris() {
        val variants =
            parseHlsVariants(masterPlaylist, "https://cdn.example/tv/73375/master.m3u8")

        assertEquals(3, variants.size)
        assertEquals("1080p", variants[0].label)
        assertEquals(1080, variants[0].height)
        assertEquals(1920, variants[0].width)
        assertEquals(5_000_000, variants[0].bandwidth)
        assertEquals(
            "https://cdn.example/tv/73375/1080/index.m3u8",
            variants[0].url
        )
        assertEquals("720p", variants[1].label)
        assertEquals("https://cdn.example/abs/720.m3u8", variants[1].url)
        assertEquals("360p", variants[2].label)
        assertEquals("https://cdn2.example/360.m3u8", variants[2].url)
    }

    @Test
    fun hls_metadata_qualities_label_variants_without_resolution_by_bitrate() {
        val playlist =
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1000000
            fallback/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720
            hd/index.m3u8
            """
                .trimIndent()

        val qualities = parseHlsQualities(playlist, "https://cdn.example/master.m3u8")

        assertEquals(listOf("1.0 Mbps", "720p"), qualities.map { it.label })
        assertEquals(listOf(0, 720), qualities.map { it.height })
        assertEquals(listOf(1_000_000, 2_000_000), qualities.map { it.bitrate })
        assertTrue(qualities.all { it.url.isBlank() })
    }

    @Test
    fun resolution_labels_and_tiers_match_the_expected_names() {
        assertEquals("1080p", qualityLabel(1080))
        assertEquals("Full HD", qualityTier(1080))
        assertEquals("720p", qualityLabel(720))
        assertEquals("HD", qualityTier(720))
        assertEquals("4K", qualityLabel(2160))
        assertEquals("Ultra HD", qualityTier(2160))
        assertEquals("Ultra HD", qualityTier(3840))
        assertEquals("1080p · Full HD", qualityDisplay("1080p", 1080))
        assertEquals("4K · Ultra HD", qualityDisplay(qualityLabel(2160), 2160))
        assertNull(qualityTier(360))
        assertEquals("1.5 Mbps", qualityBitrateLabel(1_500_000))
        assertEquals("2.0 Mbps", qualityBitrateLabel(2_000_000))
        assertEquals("900 kbps", qualityBitrateLabel(900_000))
        assertNull(qualityBitrateLabel(0))
    }

    @Test
    fun json_quality_list_parses_resolution_and_resolves_urls() {
        val body =
            """
            [
              {"resolution":"1080p","url":"https://cdn.example/1080.m3u8"},
              {"resolution":"720p","url":"/720.m3u8"},
              {"resolution":"4K","url":"https://cdn.example/4k.m3u8"}
            ]
            """
                .trimIndent()

        val qualities = parseJsonQualities(body, "https://cdn.example/tv/155/index.m3u8")

        assertEquals(listOf("1080p", "720p", "4K"), qualities.map { it.label })
        assertEquals(
            listOf(
                "https://cdn.example/1080.m3u8",
                "https://cdn.example/720.m3u8",
                "https://cdn.example/4k.m3u8"
            ),
            qualities.map { it.url }
        )
        assertEquals(listOf(1080, 720, 2160), qualities.map { it.height })
    }

    @Test
    fun malformed_or_empty_json_returns_no_qualities() {
        assertTrue(parseJsonQualities("").isEmpty())
        assertTrue(parseJsonQualities("[]").isEmpty())
        assertTrue(parseJsonQualities("not json").isEmpty())
        assertTrue(parseJsonQualities("[{bad").isEmpty())
        assertTrue(parseJsonQualities("""[{"resolution":"1080p"}]""").isEmpty())

        val noResolution = parseJsonQualities("""[{"url":"https://cdn.example/a.m3u8"}]""")
        assertEquals(listOf("Quality 1"), noResolution.map { it.label })
    }

    @Test
    fun inspect_expands_json_entries_and_health_checks_each_url() = runBlocking {
        val base = candidate("https://cdn.example/tv/155/list")
        val body =
            """[{"resolution":"1080p","url":"https://cdn.example/1080.m3u8"},
               {"resolution":"720p","url":"https://cdn.example/720.m3u8"}]"""
        val probed = mutableListOf<String>()
        val probes =
            mapOf(
                base.url to StreamProbe(true, "application/json", body),
                "https://cdn.example/1080.m3u8" to
                    StreamProbe(true, "application/vnd.apple.mpegurl", "#EXTM3U\n"),
                "https://cdn.example/720.m3u8" to
                    StreamProbe(true, "application/vnd.apple.mpegurl", "#EXTM3U\n")
            )

        val result =
            inspectEmbed(base) { embed ->
                probed += embed.url
                probes[embed.url] ?: StreamProbe(false)
            }

        assertEquals(2, result.size)
        assertEquals(listOf("1080p", "720p"), result.map { it.quality })
        assertEquals(
            listOf("Main 5 · Nova · 1080p", "Main 5 · Nova · 720p"),
            result.map { it.provider }
        )
        assertEquals(listOf("1080p", "720p"), result.first().qualities.map { it.label })
        assertEquals(2, result.first().qualities.map { it.url }.distinct().size)
        assertTrue(
            "every JSON entry must be health-checked",
            probed.containsAll(
                listOf("https://cdn.example/1080.m3u8", "https://cdn.example/720.m3u8")
            )
        )
        assertEquals("Nova", result.first().server)
        assertEquals("https://cdn.example/1080.m3u8", result.first().url)
    }

    @Test
    fun inspect_drops_unhealthy_json_entries() = runBlocking {
        val base = candidate("https://cdn.example/list")
        val body =
            """[{"resolution":"1080p","url":"https://cdn.example/1080.m3u8"},
               {"resolution":"720p","url":"https://cdn.example/720.m3u8"}]"""
        val probes =
            mapOf(
                base.url to StreamProbe(true, "application/json", body),
                "https://cdn.example/1080.m3u8" to StreamProbe(false),
                "https://cdn.example/720.m3u8" to
                    StreamProbe(true, "application/vnd.apple.mpegurl", "#EXTM3U")
            )

        val result = inspectEmbed(base) { embed -> probes[embed.url] ?: StreamProbe(false) }

        assertEquals(listOf("720p"), result.map { it.quality })
    }

    @Test
    fun inspect_attaches_hls_qualities_and_drops_dead_urls() = runBlocking {
        val base = candidate()
        val healthy =
            inspectEmbed(base) {
                StreamProbe(true, "application/vnd.apple.mpegurl", masterPlaylist)
            }
        assertEquals(listOf("1080p", "720p", "360p"), healthy.single().qualities.map { it.label })
        assertEquals(listOf(1080, 720, 360), healthy.single().qualities.map { it.height })
        assertTrue(healthy.single().qualities.all { it.url.isBlank() })

        val dead = inspectEmbed(base) { StreamProbe(false, "text/html", "<html>blocked</html>") }
        assertTrue(dead.isEmpty())
    }

    @Test
    fun json_quality_first_healthy_source_emits_before_a_slow_probe_finishes() = runBlocking {
        val base = candidate("https://cdn.example/list")
        val body =
            """[{"resolution":"1080p","url":"https://cdn.example/1080.m3u8"},
               {"resolution":"720p","url":"https://cdn.example/720.m3u8"}]"""
        val releaseSlow = CompletableDeferred<Unit>()
        val firstSeen = CompletableDeferred<ResolvedEmbed>()
        val result =
            async {
                inspectEmbed(
                    base,
                    onHealthy = { stream -> firstSeen.complete(stream) }
                ) { embed ->
                    when (embed.url) {
                        base.url -> StreamProbe(true, "application/json", body)

                        "https://cdn.example/1080.m3u8" ->
                            StreamProbe(true, "application/vnd.apple.mpegurl", "#EXTM3U\n")

                        "https://cdn.example/720.m3u8" -> {
                            releaseSlow.await()
                            StreamProbe(true, "application/vnd.apple.mpegurl", "#EXTM3U\n")
                        }

                        else -> StreamProbe(false)
                    }
                }
            }

        val first = withTimeout(500L) { firstSeen.await() }
        assertEquals("1080p", first.quality)
        assertFalse("the slow entry should still be running", result.isCompleted)

        releaseSlow.complete(Unit)
        val all = withTimeout(2_000L) { result.await() }
        assertEquals(listOf("1080p", "720p"), all.map { it.quality })
    }

    @Test
    fun malformed_or_empty_json_yields_no_source_but_plain_streams_still_work() = runBlocking {
        val base = candidate("https://cdn.example/list")
        assertTrue(
            "malformed JSON must not become a stream",
            inspectEmbed(base) { StreamProbe(true, "application/json", "[{broken") }.isEmpty()
        )
        assertTrue(
            "an empty JSON quality list must not become a stream",
            inspectEmbed(base) { StreamProbe(true, "application/json", "[]") }.isEmpty()
        )
        assertTrue(
            "JSON-looking body without a content type must not become a stream",
            inspectEmbed(base) { StreamProbe(true, null, "  [{broken") }.isEmpty()
        )

        val longList =
            "[" +
                (1..400).joinToString(",") {
                    """{"resolution":"1080p","url":"https://cdn.example/$it.m3u8"}"""
                } +
                "]"
        val truncated = longList.take(8192)
        assertEquals(8192, truncated.length)
        assertTrue(
            "a truncated JSON quality list must not masquerade as a stream",
            inspectEmbed(base) { StreamProbe(true, "application/json", truncated) }.isEmpty()
        )

        val plain = candidate("https://cdn.example/master.m3u8")
        val source =
            inspectEmbed(plain) {
                StreamProbe(true, "application/vnd.apple.mpegurl", "#EXTM3U\n#EXTINF:1,\nseg.ts")
            }
        assertEquals(listOf(plain), source)
        val dead = inspectEmbed(plain) { StreamProbe(false, "text/html", "<html>blocked</html>") }
        assertTrue(dead.isEmpty())
    }

    @Test
    fun fragmented_metadata_reads_fill_the_cap_and_parse_large_json_quality_lists() = runBlocking {
        val entries =
            (1..40).joinToString(",") { index ->
                """{"resolution":"1080p","url":"https://cdn.example/$index/${"a".repeat(
                    220
                )}.m3u8"}"""
            }
        val body = "[$entries]"
        assertTrue("fixture must exceed the old 8 KB cap", body.length > 8192)

        val bytes = body.toByteArray()
        val fragmented =
            object : InputStream() {
                private var offset = 0
                private val chunkSizes = intArrayOf(1, 7, 1024, 3, 4096, 13)

                override fun read(): Int =
                    if (offset < bytes.size) bytes[offset++].toInt() and 0xff else -1

                override fun read(buffer: ByteArray, off: Int, len: Int): Int {
                    if (offset >= bytes.size) return -1
                    val size = chunkSizes[offset % chunkSizes.size]
                    val count = minOf(size, len, bytes.size - offset)
                    bytes.copyInto(buffer, off, offset, offset + count)
                    offset += count
                    return count
                }
            }

        val text = readBoundedText(fragmented, METADATA_PROBE_BYTES)

        assertEquals(body, text)
        assertEquals(5, readBoundedText(ByteArrayInputStream(ByteArray(20)), 5).length)

        val base = candidate("https://cdn.example/list")
        val result =
            inspectEmbed(base) { embed ->
                if (embed.url == base.url) {
                    StreamProbe(true, "application/json", text)
                } else {
                    StreamProbe(true, "application/vnd.apple.mpegurl", "#EXTM3U\n")
                }
            }

        assertEquals(40, result.size)
        assertEquals(40, result.map { it.url }.distinct().size)
    }

    @Test
    fun dash_manifest_url_maps_to_dash_mime_and_is_inspected_as_a_plain_source() = runBlocking {
        val mpd =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static">
              <Period/>
            </MPD>
            """
                .trimIndent()
        val dashUrl = "https://surge.example/sacdn/index.mpd?host=abc&sc=1"

        assertEquals("dash", mimeHintFor(dashUrl))
        assertEquals("hls", mimeHintFor("https://cdn.example/master.m3u8"))
        assertEquals("mp4", mimeHintFor("https://cdn.example/video.mp4?x=1"))
        val dash = candidate(dashUrl).asStream()
        assertEquals("dash", dash.mimeHint)
        assertTrue(dash.isDash)
        assertEquals(mapOf("Referer" to "https://vidrock.to/"), dash.headers)
        assertEquals(MimeTypes.APPLICATION_MPD, MediaSources.media3MimeType(dash))
        assertEquals(
            MimeTypes.APPLICATION_M3U8,
            MediaSources.media3MimeType(candidate("https://cdn.example/master.m3u8").asStream())
        )
        assertEquals(
            MimeTypes.VIDEO_MP4,
            MediaSources.media3MimeType(candidate("https://cdn.example/v.mp4").asStream())
        )

        val base = candidate(dashUrl)
        val source = inspectEmbed(base) { StreamProbe(true, "application/dash+xml", mpd) }
        assertEquals(listOf(base), source)
        assertTrue(source.single().qualities.isEmpty())

        assertTrue(
            "an HTML error page at an .mpd URL must not become a source",
            inspectEmbed(base) { StreamProbe(false, "text/html", "<html>blocked</html>") }
                .isEmpty()
        )
        assertTrue(
            "a JSON-looking body at an .mpd URL must not become a source",
            inspectEmbed(base) { StreamProbe(true, "application/json", "[{broken") }.isEmpty()
        )
    }

    @Test
    fun dash_mime_wins_over_mp4_in_manifest_path_or_query() {
        val dashUrl = "https://cdn.example/video.mp4/index.mpd?fallback=video.mp4"
        val dash = candidate(dashUrl).asStream()

        assertEquals("dash", mimeHintFor(dashUrl))
        assertEquals("dash", dash.mimeHint)
        assertTrue(dash.isDash)
        assertFalse("a DASH manifest must not route as MP4", dash.isProgressive)
        assertEquals(MimeTypes.APPLICATION_MPD, MediaSources.media3MimeType(dash))

        val mp4 = candidate("https://cdn.example/video.mp4?token=1").asStream()
        assertEquals("mp4", mp4.mimeHint)
        assertFalse(mp4.isDash)
        assertTrue(mp4.isProgressive)
        assertEquals(MimeTypes.VIDEO_MP4, MediaSources.media3MimeType(mp4))
    }

    @Test
    fun source_supporting_text_omits_auto_quality_entries() {
        val masterUrl = "https://cdn.example/master.m3u8"
        val source =
            ResolvedEmbed(
                url = masterUrl,
                headers = emptyMap(),
                provider = "Main 1 · Nova",
                server = "Nova",
                qualities =
                    listOf(
                        StreamQuality("Auto", url = masterUrl, height = 0),
                        StreamQuality("Auto HLS", height = 0),
                        StreamQuality("720p", height = 720),
                        StreamQuality("486p", height = 486)
                    )
            ).asStream()

        val supporting = sourceSupportingText(source, 0, setOf(masterUrl))

        assertTrue(supporting.contains("720p / 486p"))
        assertFalse(supporting.contains("Auto"))
    }

    @Test
    fun source_supporting_text_hides_dead_resolution_urls() {
        val healthyUrl = "https://cdn.example/1080.m3u8"
        val deadUrl = "https://cdn.example/720.m3u8"
        val jsonSource =
            ResolvedEmbed(
                url = healthyUrl,
                headers = emptyMap(),
                provider = "Main 5 · Nova · 1080p",
                server = "Nova",
                language = "English",
                flag = "🇺🇸",
                quality = "1080p",
                qualities =
                    listOf(
                        StreamQuality("1080p", url = healthyUrl, height = 1080),
                        StreamQuality("720p", url = deadUrl, height = 720)
                    )
            ).asStream()

        val supporting = sourceSupportingText(jsonSource, 1, setOf(healthyUrl))

        assertTrue(supporting.contains("1080p"))
        assertFalse(
            "a dead quality URL must not appear in the Sources row",
            supporting.contains("720p")
        )
        assertTrue(supporting.contains("English"))
        assertTrue(supporting.contains("🇺🇸"))

        val hlsSource =
            ResolvedEmbed(
                url = "https://cdn.example/master.m3u8",
                headers = emptyMap(),
                provider = "Main 5 · Nova",
                server = "Nova",
                qualities =
                    listOf(
                        StreamQuality("1080p", height = 1080),
                        StreamQuality("720p", height = 720)
                    )
            ).asStream()
        val hlsSupporting =
            sourceSupportingText(hlsSource, 0, setOf("https://cdn.example/master.m3u8"))
        assertTrue(hlsSupporting.contains("1080p / 720p"))
    }
}
