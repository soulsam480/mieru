package cx.miruro.app

import cx.miruro.app.data.embed.HlsSegmentValidator
import cx.miruro.app.data.embed.StreamHealthCheck
import cx.miruro.app.data.embed.StreamHttpFetcher
import cx.miruro.app.data.embed.StreamHttpResponse
import cx.miruro.app.data.embed.inspectEmbed
import cx.miruro.app.data.embed.isIsoBmffPayload
import cx.miruro.app.data.embed.isMpegTsPayload
import cx.miruro.app.data.embed.isPlaceholderImage
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HLS first-payload checks: dead placeholders fail, real TS and fMP4 playlists pass. */
class HlsSegmentValidationTest {

    private fun resource(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) { "missing $name" }
            .use { it.readBytes().decodeToString() }

    private data class FetchRecord(
        val url: String,
        val headers: Map<String, String>,
        val rangeBytes: Int?,
        val maxBytes: Int
    )

    private class FakeFetcher(
        private val handler: suspend (String, Map<String, String>, Int?, Int) -> StreamHttpResponse?
    ) : StreamHttpFetcher {
        val requests = Collections.synchronizedList(mutableListOf<FetchRecord>())

        override suspend fun fetch(
            url: String,
            headers: Map<String, String>,
            rangeBytes: Int?,
            maxBytes: Int
        ): StreamHttpResponse? {
            requests += FetchRecord(url, headers, rangeBytes, maxBytes)
            return handler(url, headers, rangeBytes, maxBytes)
        }
    }

    private fun response(
        url: String,
        bytes: ByteArray,
        code: Int = 200,
        contentType: String? = "application/vnd.apple.mpegurl",
        finalUrl: String = url
    ) = StreamHttpResponse(code, contentType, bytes, finalUrl)

    private fun tsSegment() = byteArrayOf(0x47, 0x40, 0x11, 0x10, 0x00, 0x42, 0xf0.toByte(), 0x25)

    private val mediaPlaylist = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\nseg.ts\n"
    private val headers = mapOf("Referer" to "https://player.vidzee.wtf/")

    @Test
    fun accepts_mpeg_ts_with_actual_or_misleading_content_types() = runBlocking {
        for (type in listOf("video/mp2t", "image/jpeg", "application/xml")) {
            val fetcher =
                FakeFetcher { url, _, _, _ ->
                    response(url, tsSegment(), contentType = type)
                }
            val check =
                HlsSegmentValidator(fetcher)
                    .validate(mediaPlaylist, "https://cdn.example/index.m3u8", headers)
            assertTrue("TS must pass with content-type $type", check.accepted)
            assertEquals("mpegts", check.reason)
            assertEquals(1, fetcher.requests.size)
            assertEquals("https://cdn.example/seg.ts", fetcher.requests.single().url)
            assertEquals(2048, fetcher.requests.single().rangeBytes)
            assertEquals(headers, fetcher.requests.single().headers)
        }
        assertTrue(isMpegTsPayload(tsSegment()))
        assertFalse(isMpegTsPayload(byteArrayOf(0x00, 0x47)))
    }

    @Test
    fun accepts_fmp4_vidy_miami_ext_map_variant_and_segment() = runBlocking {
        val master = resource("vidy_miami_fmp4_master.m3u8")
        val variant = resource("vidy_miami_fmp4_variant.m3u8")
        val masterUrl =
            "https://moon.goldenkite.top/vd/UGRKRVY2aEhNYjJQOFdwTFpyZ3J0ZzpXLTBldndhTjJuOXF5WVJrU3U1dzd3/master.m3u8?s=fixture"
        val variantUrl =
            "https://moon.goldenkite.top/vd/UGRKRVY2aEhNYjJQOFdwTFpyZ3J0ZzpXLTBldndhTjJuOXF5WVJrU3U1dzd3/sd/161/index-s2160p-v1-a1.m3u8?s=fixture"
        val segmentUrl =
            "https://wisecanvas.top/vd/UGRKRVY2aEhNYjJQOFdwTFpyZ3J0ZzpXLTBldndhTjJuOXF5WVJrU3U1dzd3/seg-1-s2160p-v1-a1.m4s"
        val fetcher =
            FakeFetcher { url, _, rangeBytes, _ ->
                when (url) {
                    variantUrl -> response(url, variant.toByteArray())

                    segmentUrl ->
                        response(
                            url,
                            byteArrayOf(
                                0x00,
                                0x00,
                                0x15,
                                0xc8.toByte(),
                                0x6d,
                                0x6f,
                                0x6f,
                                0x66,
                                0x00,
                                0x00,
                                0x00,
                                0x10,
                                0x6d,
                                0x66,
                                0x68,
                                0x64
                            ),
                            code = 206,
                            contentType = "video/mp2t",
                            finalUrl = segmentUrl
                        )

                    else -> {
                        assertTrue("unexpected url $url range=$rangeBytes", false)
                        null
                    }
                }
            }
        val check =
            HlsSegmentValidator(fetcher).validate(master, masterUrl, headers)
        assertTrue(check.accepted)
        assertEquals("bmff", check.reason)
        assertEquals(206, check.status)
        assertEquals(16, check.bytes)
        assertEquals(2, fetcher.requests.size)
        assertEquals(variantUrl, fetcher.requests[0].url)
        assertEquals(null, fetcher.requests[0].rangeBytes)
        assertEquals(64 * 1024, fetcher.requests[0].maxBytes)
        assertEquals(segmentUrl, fetcher.requests[1].url)
        assertEquals(2048, fetcher.requests[1].rangeBytes)
        assertTrue(isIsoBmffPayload(byteArrayOf(0, 0, 0, 0x18, 0x66, 0x74, 0x79, 0x70)))
    }

    @Test
    fun ext_map_init_uri_is_used_when_the_playlist_has_no_media_segment() = runBlocking {
        val playlist =
            """
            #EXTM3U
            #EXT-X-MAP:URI="https://wisecanvas.top/vd/fixture/init-s2160p-v1-a1.mp4"
            """
                .trimIndent()
        val initUrl = "https://wisecanvas.top/vd/fixture/init-s2160p-v1-a1.mp4"
        val fetcher =
            FakeFetcher { url, _, _, _ ->
                response(
                    url,
                    byteArrayOf(
                        0x00,
                        0x00,
                        0x00,
                        0x18,
                        0x66,
                        0x74,
                        0x79,
                        0x70,
                        0x69,
                        0x73,
                        0x6f,
                        0x6d
                    )
                )
            }
        val check =
            HlsSegmentValidator(fetcher)
                .validate(playlist, "https://moon.example/master.m3u8", headers)
        assertTrue(check.accepted)
        assertEquals("bmff", check.reason)
        assertEquals(initUrl, fetcher.requests.single().url)
    }

    @Test(timeout = 10_000)
    fun rejects_printable_text_that_starts_with_ts_sync_or_contains_bmff_box_names() = runBlocking {
        val printableTs = "Gateway Timeout".toByteArray()
        val printableBmff = "AAAAftyp".toByteArray()
        val printableMoof = "AAAAmoof".toByteArray()

        assertFalse(isMpegTsPayload(printableTs))
        assertFalse(isIsoBmffPayload(printableBmff))
        assertFalse(isIsoBmffPayload(printableMoof))

        for ((name, body) in listOf("ts-text" to printableTs, "bmff-text" to printableBmff)) {
            val fetcher =
                FakeFetcher { url, _, _, _ ->
                    response(url, body, code = 206, contentType = "video/mp2t")
                }
            val check =
                HlsSegmentValidator(fetcher)
                    .validate(mediaPlaylist, "https://cdn.example/index.m3u8", headers)
            assertFalse("$name must be rejected", check.accepted)
            assertEquals("$name reason", "text-body", check.reason)
        }
    }

    @Test(timeout = 10_000)
    fun mpegts_checks_packet_boundaries_and_rejects_invalid_sync_structure() = runBlocking {
        fun packets(count: Int): ByteArray {
            val bytes = ByteArray(188 * count)
            for (index in 0 until count) bytes[index * 188] = 0x47
            return bytes
        }

        val twoPackets = packets(2)
        assertTrue(isMpegTsPayload(twoPackets))
        assertTrue(isMpegTsPayload(packets(1)))
        assertFalse(isMpegTsPayload(byteArrayOf(0x47)))
        assertFalse(isMpegTsPayload(byteArrayOf(0x47, 0x00, 0x00)))

        val badSecond = twoPackets.copyOf()
        badSecond[188] = 0x00
        assertFalse(isMpegTsPayload(badSecond))

        val goodFetcher =
            FakeFetcher { url, _, _, _ ->
                response(url, twoPackets, code = 206, contentType = "application/xml")
            }
        val good =
            HlsSegmentValidator(goodFetcher)
                .validate(mediaPlaylist, "https://cdn.example/index.m3u8", headers)
        assertTrue(good.accepted)
        assertEquals("mpegts", good.reason)

        val badFetcher =
            FakeFetcher { url, _, _, _ ->
                response(url, badSecond, code = 206, contentType = "video/mp2t")
            }
        val bad =
            HlsSegmentValidator(badFetcher)
                .validate(mediaPlaylist, "https://cdn.example/index.m3u8", headers)
        assertFalse(bad.accepted)
        assertEquals("invalid-mpegts", bad.reason)
    }

    @Test(timeout = 10_000)
    fun bmff_checks_box_size_and_rejects_printable_or_invalid_headers() = runBlocking {
        assertTrue(isIsoBmffPayload(byteArrayOf(0, 0, 0, 0x18) + "ftyp".encodeToByteArray()))
        assertTrue(
            isIsoBmffPayload(
                byteArrayOf(0, 0, 0x15, 0xc8.toByte()) + "moof".encodeToByteArray()
            )
        )
        assertFalse(isIsoBmffPayload("AAAAftyp".toByteArray()))
        assertFalse(isIsoBmffPayload("AAAAftyp".toByteArray() + byteArrayOf(0, 0, 0, 0)))
        assertFalse(isIsoBmffPayload(byteArrayOf(0, 0, 0, 4) + "ftyp".encodeToByteArray()))
        assertFalse(isIsoBmffPayload(byteArrayOf(0, 0, 0, 0x18) + "moo".encodeToByteArray()))

        val invalidSize = byteArrayOf(0, 0, 0, 4) + "ftyp".encodeToByteArray()
        val invalidFetcher =
            FakeFetcher { url, _, _, _ ->
                response(url, invalidSize, code = 206, contentType = "video/mp4")
            }
        val invalid =
            HlsSegmentValidator(invalidFetcher)
                .validate(mediaPlaylist, "https://cdn.example/index.m3u8", headers)
        assertFalse(invalid.accepted)
        assertEquals("invalid-bmff", invalid.reason)

        val printableFetcher =
            FakeFetcher { url, _, _, _ ->
                response(url, "AAAAftyp".toByteArray(), code = 206, contentType = "video/mp4")
            }
        val printable =
            HlsSegmentValidator(printableFetcher)
                .validate(mediaPlaylist, "https://cdn.example/index.m3u8", headers)
        assertFalse(printable.accepted)
        assertEquals("text-body", printable.reason)
    }

    @Test
    fun master_playlist_follows_relative_variant_then_media_ts() = runBlocking {
        val master =
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
            1080/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360
            360/index.m3u8
            """
                .trimIndent()
        val fetcher =
            FakeFetcher { url, _, rangeBytes, _ ->
                when {
                    rangeBytes == null && url.endsWith("/1080/index.m3u8") ->
                        response(
                            url,
                            mediaPlaylist.toByteArray(),
                            finalUrl = "https://cdn.example/path/1080/index.m3u8"
                        )

                    url.endsWith("/1080/seg.ts") ->
                        response(url, tsSegment(), code = 206, contentType = "video/mp2t")

                    else -> null
                }
            }
        val check =
            HlsSegmentValidator(fetcher)
                .validate(master, "https://cdn.example/path/master.m3u8", headers)
        assertTrue(check.accepted)
        assertEquals("mpegts", check.reason)
        assertEquals(
            listOf(
                "https://cdn.example/path/1080/index.m3u8",
                "https://cdn.example/path/1080/seg.ts"
            ),
            fetcher.requests.map { it.url }
        )
        assertEquals(headers, fetcher.requests[1].headers)
    }

    @Test
    fun rejects_png_webp_jpeg_and_gif_placeholder_images() = runBlocking {
        val placeholders =
            mapOf(
                "png" to
                    byteArrayOf(
                        0x89.toByte(),
                        0x50,
                        0x4E,
                        0x47,
                        0x0D,
                        0x0A,
                        0x1A,
                        0x0A
                    ),
                "webp" to
                    "RIFF@\u0000\u0000\u0000WEBPVP8X".toByteArray(Charsets.ISO_8859_1),
                "jpeg" to byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()),
                "gif" to "GIF89a".toByteArray(Charsets.ISO_8859_1)
            )
        for ((name, bytes) in placeholders) {
            assertTrue("$name must be detected as an image", isPlaceholderImage(bytes))
            val fetcher =
                FakeFetcher { url, _, _, _ ->
                    response(url, bytes, code = 206, contentType = "image/jpeg")
                }
            val check =
                HlsSegmentValidator(fetcher)
                    .validate(mediaPlaylist, "https://cdn.example/index.m3u8", headers)
            assertFalse("$name placeholder must be rejected", check.accepted)
            assertEquals("placeholder-image", check.reason)
            assertEquals(bytes.size, check.bytes)
        }
    }

    @Test
    fun rejects_json_errors_html_text_and_non_2xx_segment_responses() = runBlocking {
        val jsonBody = """{"code":4404,"error":"get resource"}"""
        val htmlBody = "<!doctype html><html>blocked</html>"
        for ((name, code, body) in listOf(
            Triple("json", 200, jsonBody),
            Triple("html", 200, htmlBody),
            Triple("text", 200, "error"),
            Triple("404-json", 404, jsonBody),
            Triple("502-html", 502, htmlBody),
            Triple("empty", 200, "")
        )) {
            val fetcher =
                FakeFetcher { url, _, _, _ ->
                    response(url, body.toByteArray(), code = code, contentType = "application/json")
                }
            val check =
                HlsSegmentValidator(fetcher)
                    .validate(mediaPlaylist, "https://cdn.example/index.m3u8", headers)
            assertFalse("$name must be rejected", check.accepted)
            val expectedReason =
                when {
                    code !in 200..299 -> "segment-status-$code"
                    body.isEmpty() -> "segment-empty"
                    body.startsWith("{") || body.startsWith("<") -> "error-body"
                    else -> "text-body"
                }
            assertEquals(name, expectedReason, check.reason)
        }
    }

    @Test
    fun variant_errors_and_segment_fetch_exceptions_are_rejected_without_throwing() = runBlocking {
        val master =
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nvariant.m3u8\n"
        val nullVariant =
            HlsSegmentValidator(FakeFetcher { _, _, _, _ -> null })
                .validate(master, "https://cdn.example/master.m3u8", headers)
        assertFalse(nullVariant.accepted)
        assertEquals("variant-fetch-failed", nullVariant.reason)

        val variant404 =
            HlsSegmentValidator(
                FakeFetcher { url, _, _, _ ->
                    response(url, ByteArray(0), code = 404, contentType = "text/html")
                }
            )
                .validate(master, "https://cdn.example/master.m3u8", headers)
        assertFalse(variant404.accepted)
        assertEquals("variant-status-404", variant404.reason)
        assertEquals(404, variant404.status)

        val variantHtml =
            HlsSegmentValidator(
                FakeFetcher { url, _, _, _ ->
                    response(url, "<html>blocked</html>".toByteArray(), code = 200)
                }
            )
                .validate(master, "https://cdn.example/master.m3u8", headers)
        assertFalse(variantHtml.accepted)
        assertEquals("variant-not-hls", variantHtml.reason)

        val nullSegment =
            HlsSegmentValidator(FakeFetcher { _, _, _, _ -> null })
                .validate(mediaPlaylist, "https://cdn.example/index.m3u8", headers)
        assertFalse(nullSegment.accepted)
        assertEquals("segment-fetch-failed", nullSegment.reason)

        val throwingSegment =
            HlsSegmentValidator(
                FakeFetcher { _, _, _, _ -> throw IOException("timeout") }
            )
                .validate(mediaPlaylist, "https://cdn.example/index.m3u8", headers)
        assertFalse(throwingSegment.accepted)
        assertEquals("segment-fetch-failed", throwingSegment.reason)

        val slowSegment =
            HlsSegmentValidator(
                FakeFetcher { _, _, _, _ ->
                    delay(500L)
                    null
                }
            )
        val bounded =
            withTimeoutOrNull(50L) {
                slowSegment.validate(mediaPlaylist, "https://cdn.example/index.m3u8", headers)
            }
        assertEquals(null, bounded)
    }

    @Test
    fun skips_checks_for_encrypted_hls_no_segment_uri_and_dash_manifests() = runBlocking {
        val noFetch = FakeFetcher { _, _, _, _ -> error("network must not be called") }
        val validator = HlsSegmentValidator(noFetch)

        val encrypted =
            validator.validate(
                "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n#EXTINF:4,\nseg.ts\n",
                "https://cdn.example/index.m3u8",
                headers
            )
        assertTrue(encrypted.accepted)
        assertEquals("encrypted-skip", encrypted.reason)

        val noSegment =
            validator.validate(
                "#EXTM3U\n#EXT-X-VERSION:3\n",
                "https://cdn.example/master.m3u8",
                headers
            )
        assertTrue(noSegment.accepted)
        assertEquals("no-segment-uri", noSegment.reason)

        val noVariant =
            validator.validate(
                "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n",
                "https://cdn.example/master.m3u8",
                headers
            )
        assertTrue(noVariant.accepted)
        assertEquals("no-variant-uri", noVariant.reason)

        val dash =
            validator.validate(
                "<?xml version=\"1.0\"?><MPD></MPD>",
                "https://cdn.example/index.mpd",
                headers
            )
        assertTrue(dash.accepted)
        assertEquals("not-hls", dash.reason)
        assertTrue(noFetch.requests.isEmpty())
    }

    @Test
    fun stream_health_probe_applies_segment_check_and_inspector_drops_dead_hls() = runBlocking {
        val manifest = mediaPlaylist.toByteArray()
        val manifestUrl = "https://cdn.example/index.m3u8"
        val deadProbe =
            FakeFetcher { url, _, _, _ ->
                response(url, manifest, contentType = "application/vnd.apple.mpegurl")
            }
        val deadSegment =
            FakeFetcher { url, _, _, _ ->
                response(
                    url,
                    byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
                    code = 206,
                    contentType = "image/png"
                )
            }
        val deadHealth = StreamHealthCheck(deadProbe, deadSegment)
        val deadProbeResult = deadHealth.probe(manifestUrl, headers)
        assertFalse(deadProbeResult.healthy)
        assertEquals(1, deadSegment.requests.size)
        val embed = cx.miruro.app.data.embed.ResolvedEmbed(
            url = manifestUrl,
            headers = headers,
            provider = "Main 6 · Peak"
        )
        val inspected =
            inspectEmbed(embed) { candidate ->
                deadHealth.probe(candidate.url, candidate.headers)
            }
        assertTrue(inspected.isEmpty())

        val liveSegment =
            FakeFetcher { url, _, _, _ ->
                response(url, tsSegment(), code = 206, contentType = "video/mp2t")
            }
        val liveHealth = StreamHealthCheck(deadProbe, liveSegment)
        assertTrue(liveHealth.probe(manifestUrl, headers).healthy)
        val healthyInspected =
            inspectEmbed(embed) { candidate ->
                liveHealth.probe(candidate.url, candidate.headers)
            }
        assertEquals(listOf(embed), healthyInspected)

        val dashUrl = "https://cdn.example/index.mpd"
        val dashBody = "<?xml version=\"1.0\"?><MPD></MPD>".toByteArray()
        val dashProbe =
            FakeFetcher { url, _, _, _ ->
                response(url, dashBody, contentType = "application/dash+xml")
            }
        val dashSegment = FakeFetcher { _, _, _, _ -> error("DASH must not fetch segments") }
        val dashHealth = StreamHealthCheck(dashProbe, dashSegment)
        assertTrue(dashHealth.probe(dashUrl, headers).healthy)
        assertTrue(dashSegment.requests.isEmpty())

        val deadHls = cx.miruro.app.data.embed.ResolvedEmbed(
            url = manifestUrl,
            headers = headers,
            provider = "Main 6 · Peak"
        )
        val dashEmbed = cx.miruro.app.data.embed.ResolvedEmbed(
            url = dashUrl,
            headers = headers,
            provider = "Main 1 · Nashville · Auto"
        )
        val mixedProbe =
            FakeFetcher { url, _, _, _ ->
                if (url == manifestUrl) {
                    response(url, manifest)
                } else {
                    response(url, dashBody, contentType = "application/dash+xml")
                }
            }
        val mixedSegment =
            FakeFetcher { url, _, _, _ ->
                response(
                    url,
                    byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
                    code = 206,
                    contentType = "image/png"
                )
            }
        val mixedHealth = StreamHealthCheck(mixedProbe, mixedSegment)
        val kept = mixedHealth.healthy(listOf(deadHls, dashEmbed))
        assertEquals(listOf(dashEmbed), kept)
        assertTrue(mixedSegment.requests.single().url.endsWith("/seg.ts"))
        assertTrue(dashSegment.requests.isEmpty())
    }
}
