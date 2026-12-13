package cx.miruro.app

import cx.miruro.app.data.Subtitle
import cx.miruro.app.data.embed.MirrorSource
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import cx.miruro.app.data.embed.SourceStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The resolve cache keeps its entries across process death, until the signed URLs expire. */
class ResolvedPlaybackCacheTest {

    private fun tempFile(name: String) = File(Files.createTempDirectory("resolved").toFile(), name)

    private fun embed(label: String) = ResolvedEmbed(
        url = "https://cdn.example/$label.m3u8",
        headers = mapOf("Referer" to "https://mirror.example/"),
        provider = label
    )

    private fun source(label: String) = SourceStream(
        label = label,
        stream = embed(label),
        origin = "https://$label.example/tv/1/1/1"
    )

    private fun hit(vararg labels: String) = ResolvedPlaybackCache.Hit(
        sources = labels.map(::source),
        caption = "S1 E1",
        untried = listOf(MirrorSource("later", "https://later.example/tv/1/1/1")),
        subtitles = listOf(Subtitle(language = "eng", file = "https://subs.example/e.vtt"))
    )

    private fun key(id: String = "show") = ResolvedPlaybackCache.Key(id, "TV", 1, 1)

    @Test
    fun an_entry_survives_a_new_store_instance() {
        val file = tempFile("resolved-playback.json")
        ResolvedPlaybackCache.attach(file)
        ResolvedPlaybackCache.put(key(), hit("Nova"))

        ResolvedPlaybackCache.attach(file)
        val loaded = ResolvedPlaybackCache.get(key())

        assertNotNull("entry did not survive the file round trip", loaded)
        assertEquals(listOf("Nova"), loaded!!.sources.map { it.label })
        assertEquals("https://cdn.example/Nova.m3u8", loaded.sources.first().stream.url)
        assertEquals("https://Nova.example/tv/1/1/1", loaded.sources.first().origin)
        assertEquals(1, loaded.subtitles.size)
        assertEquals(listOf("later"), loaded.untried.map { it.label })
    }

    @Test
    fun entries_expire_after_the_twenty_minute_ttl() {
        val now = 1_700_000_000_000L
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        ResolvedPlaybackCache.put(key(), hit("Nova"), now = now)

        assertNotNull(ResolvedPlaybackCache.get(key(), now = now + 19 * 60 * 1000L))
        assertNull(ResolvedPlaybackCache.get(key(), now = now + 21 * 60 * 1000L))
    }

    @Test
    fun an_expired_file_entry_is_not_reloaded() {
        val file = tempFile("resolved-playback.json")
        ResolvedPlaybackCache.attach(file)
        ResolvedPlaybackCache.put(key(), hit("Nova"), now = 1_000_000L)

        ResolvedPlaybackCache.attach(file)

        assertNull(ResolvedPlaybackCache.get(key()))
    }

    @Test
    fun only_the_newest_hundred_entries_are_kept() {
        val base = System.currentTimeMillis()
        ResolvedPlaybackCache.attach(tempFile("resolved-playback.json"))
        repeat(105) { index ->
            ResolvedPlaybackCache.put(key("show-$index"), hit("Nova"), now = base + index)
        }

        assertNull(
            "the oldest entry should have been evicted",
            ResolvedPlaybackCache.get(key("show-0"))
        )
        assertNotNull(ResolvedPlaybackCache.get(key("show-104")))
    }

    @Test
    fun demote_moves_the_failed_source_to_the_end_and_persists() {
        val file = tempFile("resolved-playback.json")
        ResolvedPlaybackCache.attach(file)
        ResolvedPlaybackCache.put(key(), hit("Nova", "Atlas"))

        val demoted = ResolvedPlaybackCache.demote(key(), "Nova")

        assertEquals("Nova", demoted?.label)
        ResolvedPlaybackCache.attach(file)
        assertEquals(
            listOf("Atlas", "Nova"),
            ResolvedPlaybackCache.get(key())!!.sources.map { it.label }
        )
    }

    @Test
    fun add_source_appends_it_and_retires_its_mirror() {
        val file = tempFile("resolved-playback.json")
        ResolvedPlaybackCache.attach(file)
        ResolvedPlaybackCache.put(key(), hit("Nova"))
        val later =
            SourceStream(
                label = "Atlas",
                stream = embed("Atlas"),
                origin = "https://later.example/tv/1/1/1"
            )

        ResolvedPlaybackCache.addSource(key(), later)

        val loaded = ResolvedPlaybackCache.get(key())!!
        assertEquals(listOf("Nova", "Atlas"), loaded.sources.map { it.label })
        assertTrue("the resolved mirror is still listed as untried", loaded.untried.isEmpty())
    }

    @Test
    fun an_entry_without_origin_decodes_with_the_default() {
        val file = tempFile("resolved-playback.json")
        val now = System.currentTimeMillis()
        file.writeText(
            """
            {"entries":[{"resolvedAt":$now,
            "key":{"mediaId":"show","kind":"TV","season":1,"episode":1},
            "hit":{"sources":[{"label":"Nova","stream":
            {"url":"https://cdn.example/Nova.m3u8","headers":{},"provider":"Nova"}}],
            "caption":"S1 E1","untried":[],"subtitles":[]}}]}
            """
                .trimIndent()
        )

        ResolvedPlaybackCache.attach(file)

        val loaded = ResolvedPlaybackCache.get(key())!!
        assertEquals("Nova", loaded.sources.first().label)
        assertEquals("", loaded.sources.first().origin)
    }

    @Test
    fun late_subtitles_update_the_entry_and_bump_the_revision() {
        val file = tempFile("resolved-playback.json")
        ResolvedPlaybackCache.attach(file)
        ResolvedPlaybackCache.put(key(), hit("Nova"))
        val before = ResolvedPlaybackCache.revision.value
        val tracks = listOf(Subtitle(language = "eng", file = "https://subs.example/late.vtt"))

        ResolvedPlaybackCache.addSubtitles(key(), tracks)

        assertEquals(tracks, ResolvedPlaybackCache.get(key())!!.subtitles)
        assertTrue(
            "the cache did not announce the late subtitles",
            ResolvedPlaybackCache.revision.value > before
        )
        ResolvedPlaybackCache.attach(file)
        assertEquals(tracks, ResolvedPlaybackCache.get(key())!!.subtitles)
    }
}
