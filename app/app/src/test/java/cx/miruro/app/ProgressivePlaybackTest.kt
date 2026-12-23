package cx.miruro.app

import cx.miruro.app.data.Subtitle
import cx.miruro.app.data.embed.MirrorRankStore
import cx.miruro.app.data.embed.MirrorSource
import cx.miruro.app.data.embed.PlaybackRequest
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import cx.miruro.app.data.embed.SourceStream
import cx.miruro.app.data.embed.StreamQuality
import cx.miruro.app.data.embed.appendEmbedOptions
import cx.miruro.app.data.embed.asStream
import cx.miruro.app.data.embed.demoteFailedSource
import cx.miruro.app.data.embed.initialEmbedOptions
import cx.miruro.app.data.embed.orderCachedSources
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Model, cache and handoff plumbing: every source arrives, survives disk, and dedupes by identity. */
class ProgressivePlaybackTest {

    private fun tempFile(name: String) =
        File(Files.createTempDirectory("progressive").toFile(), name)

    private fun key(id: String = "show") = ResolvedPlaybackCache.Key(id, "TV", 1, 1)

    private fun embed(
        label: String,
        server: String,
        url: String,
        language: String = "",
        flag: String = "",
        quality: String = "",
        qualities: List<StreamQuality> = emptyList()
    ) = ResolvedEmbed(
        url = url,
        headers = mapOf("Referer" to "https://vidrock.to/"),
        provider = label,
        server = server,
        language = language,
        flag = flag,
        quality = quality,
        qualities = qualities
    )

    private fun source(
        label: String,
        server: String,
        url: String,
        language: String = "English",
        flag: String = "f"
    ) = SourceStream(
        label = label,
        stream = embed(label, server, url, language, flag),
        origin = "https://vidrock.to/tv/73375/2/1"
    )

    @Test
    fun cache_roundtrip_persists_all_sources_and_quality_metadata() {
        val file = tempFile("resolved-playback.json")
        ResolvedPlaybackCache.attach(file)
        val qualities =
            listOf(
                StreamQuality("1080p", width = 1920, height = 1080),
                StreamQuality("720p", width = 1280, height = 720)
            )
        val hit =
            ResolvedPlaybackCache.Hit(
                sources =
                    listOf(
                        SourceStream(
                            label = "Main 5 · Nova",
                            stream =
                                embed(
                                    "Main 5 · Nova",
                                    "Nova",
                                    "https://cdn.example/Nova.m3u8",
                                    language = "English",
                                    flag = "🇺🇸",
                                    qualities = qualities
                                ),
                            origin = "https://vidrock.to/tv/73375/2/1"
                        ),
                        SourceStream(
                            label = "Main 5 · Atlas · 720p",
                            stream =
                                embed(
                                    "Main 5 · Atlas · 720p",
                                    "Atlas",
                                    "https://cdn.example/Atlas-720.m3u8",
                                    quality = "720p",
                                    qualities = listOf(
                                        StreamQuality(
                                            "720p",
                                            url = "https://cdn.example/Atlas-720.m3u8",
                                            height = 720
                                        )
                                    )
                                ),
                            origin = "https://vidrock.to/tv/73375/2/1"
                        )
                    ),
                caption = "S2 E1",
                untried = listOf(MirrorSource("Main 2", "https://viduki.net/1/tv/1/2/1"))
            )
        val k = key("roundtrip")
        ResolvedPlaybackCache.put(k, hit)

        ResolvedPlaybackCache.attach(file)
        val loaded = ResolvedPlaybackCache.get(k)!!

        assertEquals(2, loaded.sources.size)
        assertEquals(hit.sources, loaded.sources)
        val nova = loaded.sources.first().stream
        assertEquals("Nova", nova.server)
        assertEquals("English", nova.language)
        assertEquals("🇺🇸", nova.flag)
        assertEquals(listOf("1080p", "720p"), nova.qualities.map { it.label })
        val atlas = loaded.sources.last().stream
        assertEquals("720p", atlas.quality)
        assertEquals("https://cdn.example/Atlas-720.m3u8", atlas.qualities.single().url)
    }

    @Test
    fun old_cache_json_without_new_fields_decodes_with_defaults() {
        val file = tempFile("resolved-playback.json")
        val now = System.currentTimeMillis()
        file.writeText(
            """
            {"entries":[{"resolvedAt":$now,
            "key":{"mediaId":"old","kind":"TV","season":1,"episode":1},
            "hit":{"sources":[
              {"label":"Main 5 · Nova","stream":{"url":"https://cdn.example/Nova.m3u8","headers":{},"provider":"Main 5 · Nova"},"origin":"https://vidrock.to/tv/1/1/1"},
              {"label":"Main 5 · Atlas","stream":{"url":"https://cdn.example/Atlas.m3u8","headers":{},"provider":"Main 5 · Atlas"},"origin":"https://vidrock.to/tv/1/1/1"}
            ],"caption":"S1 E1","untried":[],"subtitles":[]}}]}
            """.trimIndent()
        )

        ResolvedPlaybackCache.attach(file)
        val loaded = ResolvedPlaybackCache.get(key("old"))!!

        assertEquals(2, loaded.sources.size)
        val nova = loaded.sources.first().stream
        assertEquals("", nova.server)
        assertEquals("", nova.language)
        assertEquals("", nova.flag)
        assertEquals("", nova.quality)
        assertTrue(nova.qualities.isEmpty())
    }

    @Test
    fun dedupe_uses_stable_source_identity_not_the_label_alone() {
        val file = tempFile("resolved-playback.json")
        ResolvedPlaybackCache.attach(file)
        val k = key("dedupe")
        val first = source("Main 5 · Nova", "Nova", "https://cdn.example/a.m3u8")
        val sameLabel = source("Main 5 · Nova", "Nova", "https://cdn.example/b.m3u8")
        ResolvedPlaybackCache.put(
            k,
            ResolvedPlaybackCache.Hit(
                sources = listOf(first, sameLabel),
                caption = "S1 E1",
                untried = listOf(MirrorSource("Main 5", "https://vidrock.to/tv/1/1/1"))
            )
        )
        assertEquals(2, ResolvedPlaybackCache.get(k)!!.sources.size)

        ResolvedPlaybackCache.addSource(k, first.copy())
        assertEquals(
            "an exact duplicate must not append",
            2,
            ResolvedPlaybackCache.get(k)!!.sources.size
        )

        val third = source("Main 5 · Nova", "Nova", "https://cdn.example/c.m3u8")
        ResolvedPlaybackCache.addSource(k, third)
        val loaded = ResolvedPlaybackCache.get(k)!!
        assertEquals(3, loaded.sources.size)
        assertEquals(
            listOf(
                "https://cdn.example/a.m3u8",
                "https://cdn.example/b.m3u8",
                "https://cdn.example/c.m3u8"
            ),
            loaded.sources.map { it.stream.url }
        )
    }

    @Test
    fun settle_origin_only_removes_the_matching_untried_mirror() {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        val k = key("settle")
        ResolvedPlaybackCache.put(
            k,
            ResolvedPlaybackCache.Hit(
                sources = listOf(source("Main 5 · Nova", "Nova", "https://cdn.example/a.m3u8")),
                caption = "S1 E1",
                untried =
                    listOf(
                        MirrorSource("Main 2", "https://viduki.net/1/tv/1/1/1"),
                        MirrorSource("Main 5", "https://vidrock.to/tv/1/1/1")
                    )
            )
        )

        ResolvedPlaybackCache.settleOrigin(k, "https://vidrock.to/tv/1/1/1")

        val loaded = ResolvedPlaybackCache.get(k)!!
        assertEquals(listOf("Main 2"), loaded.untried.map { it.label })
    }

    @Test
    fun cached_hit_exposes_every_source_with_healthy_ones_first() {
        val one = source("A", "Nova", "https://cdn.example/a.m3u8")
        val two = source("B", "Atlas", "https://cdn.example/b.m3u8")
        val three = source("C", "Vega", "https://cdn.example/c.m3u8")

        val ordered = orderCachedSources(listOf(one to false, two to true, three to true))

        assertEquals(
            listOf("B", "C", "A"),
            ordered.map { it.label }
        )
        assertEquals("all three cached sources remain exposed", 3, ordered.size)
    }

    @Test
    fun handoff_exposes_all_sources_and_appends_without_touching_existing_options() {
        val sources =
            (1..5).map { index ->
                source(
                    "Main 5 · Server$index",
                    "Server$index",
                    "https://cdn.example/$index.m3u8",
                    flag = "flag-$index"
                ).copy(
                    stream =
                        embed(
                            "Main 5 · Server$index",
                            "Server$index",
                            "https://cdn.example/$index.m3u8",
                            language = "English",
                            flag = "flag-$index",
                            qualities =
                                listOf(
                                    StreamQuality(
                                        "1080p",
                                        width = 1920,
                                        height = 1080
                                    )
                                )
                        )
                )
            }
        val first = sources.first()
        val request =
            PlaybackRequest(
                stream = first.stream,
                title = "Show",
                caption = "S1 E1",
                mediaId = "show",
                kind = "TV",
                poster = null,
                season = 1,
                episode = 1,
                sources = sources,
                subtitles = listOf(Subtitle(language = "eng", file = "https://subs.example/e.vtt"))
            )

        val options = initialEmbedOptions(request)
        assertEquals(5, options.size)
        assertEquals(
            sources.map { it.stream.provider },
            options.map { it.label }
        )
        assertEquals("Server3", options[2].stream.server)
        assertEquals("English", options[2].stream.language)
        assertEquals("flag-3", options[2].stream.flag)
        assertEquals(listOf("1080p"), options[2].stream.qualities.map { it.label })
        assertEquals(1, options[2].subtitleCount)

        val existingFirst = options.first()
        val later =
            source("Main 5 · Server6", "Server6", "https://cdn.example/6.m3u8")
        val duplicateLabelNewUrl =
            source("Main 5 · Server1", "Server1", "https://cdn.example/1-other.m3u8")
        val merged =
            appendEmbedOptions(
                options,
                listOf(later, sources.first(), duplicateLabelNewUrl),
                request.subtitles
            )

        assertEquals(7, merged.size)
        assertEquals("existing option identity must not change", existingFirst, merged.first())
        assertEquals(existingFirst.sourceId, merged.first().sourceId)
        assertEquals(7, merged.map { it.sourceId }.distinct().size)
        assertEquals("Main 5 · Server6", merged[5].label)
        assertEquals("https://cdn.example/1-other.m3u8", merged[6].stream.url)
    }

    @Test
    fun as_stream_carries_language_flag_quality_and_quality_list() {
        val qualities =
            listOf(StreamQuality("720p", url = "https://cdn.example/720.m3u8", height = 720))
        val stream =
            embed(
                "Main 5 · Nova · 720p",
                "Nova",
                "https://cdn.example/720.m3u8",
                language = "English",
                flag = "🇺🇸",
                quality = "720p",
                qualities = qualities
            ).asStream()

        assertEquals("Nova", stream.server)
        assertEquals("English", stream.language)
        assertEquals("🇺🇸", stream.flag)
        assertEquals("720p", stream.quality)
        assertEquals(qualities, stream.qualities)
        assertEquals("Main 5 · Nova · 720p|Nova|https://cdn.example/720.m3u8", stream.sourceId)
    }

    @Test
    fun blank_server_identity_is_canonical_across_embed_stream_options_and_cache() {
        val web = embed("Main 1", "", "https://cdn.example/list.m3u8")
        val expected = "Main 1|embed|https://cdn.example/list.m3u8"

        assertEquals("blank server normalizes once", expected, web.sourceId)
        val stream = web.asStream()
        assertEquals(expected, stream.sourceId)
        val source =
            SourceStream(
                label = "Main 1",
                stream = web,
                origin = "https://viduki.net/1/tv/1/1/1"
            )
        assertEquals(expected, source.sourceId)

        val request =
            PlaybackRequest(
                stream = web,
                title = "Show",
                caption = "S1 E1",
                mediaId = "show",
                kind = "TV",
                poster = null,
                season = 1,
                episode = 1,
                sources = listOf(source)
            )
        val options = initialEmbedOptions(request)
        assertEquals(1, options.size)
        assertEquals(expected, options.single().sourceId)

        val subtitles = listOf(Subtitle(language = "eng", file = "https://subs.example/e.vtt"))
        val firstEmission = appendEmbedOptions(options, listOf(source), subtitles)
        assertEquals(
            "a repeated session emission must not duplicate the option",
            1,
            firstEmission.size
        )
        val secondEmission = appendEmbedOptions(firstEmission, listOf(source.copy()), subtitles)
        assertEquals(1, secondEmission.size)
        assertEquals(options.single(), secondEmission.single())
    }

    @Test
    fun failed_blank_server_source_demotes_by_canonical_identity_and_marks_failure() {
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        MirrorRankStore.attach(
            File(Files.createTempDirectory("canonical-rank").toFile(), "mirror-rank.json")
        )
        val k = key("canonical-demote")
        val origin = "https://dead-mirror.example/tv/1/1/1"
        val blank =
            SourceStream(
                label = "Main 1",
                stream = embed("Main 1", "", "https://cdn.example/list.m3u8"),
                origin = origin
            )
        val other = source("Main 1 · Nova", "Nova", "https://cdn.example/nova.m3u8")
        ResolvedPlaybackCache.put(
            k,
            ResolvedPlaybackCache.Hit(
                sources = listOf(blank, other),
                caption = "S1 E1",
                untried = emptyList()
            )
        )

        val handoffSourceId = blank.stream.asStream().sourceId
        val demoted = demoteFailedSource(k, handoffSourceId)

        assertNotNull("canonical handoff identity did not find the cached source", demoted)
        assertEquals(blank.stream.url, demoted!!.stream.url)
        assertEquals(
            listOf(other.stream.url, blank.stream.url),
            ResolvedPlaybackCache.get(k)!!.sources.map { it.stream.url }
        )
        assertTrue(
            "the failed mirror was not recorded in the rank store",
            MirrorRankStore.sortKey(origin) > 0L
        )
    }
}
