package cx.miruro.app

import cx.miruro.app.data.Subtitle
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import cx.miruro.app.data.embed.SourceStream
import cx.miruro.app.data.subtitles.SubtitleRefresh
import cx.miruro.app.data.subtitles.mergeSubtitleRefresh
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cache-hit subtitle refresh: starts cached state immediately, then updates without blocking. */
class SubtitleRefreshTest {

    private fun tempFile(name: String = "resolved-playback.json") =
        File(Files.createTempDirectory("subtitle-refresh").toFile(), name)

    private fun key(id: String = "show") = ResolvedPlaybackCache.Key(id, "TV", 1, 1)

    private fun track(language: String, url: String = "https://subs.example/$language.srt") =
        Subtitle(
            language = language,
            label = language.uppercase(),
            file = url,
            format = "srt",
            isDefault = language == "en"
        )

    private fun hit(subtitles: List<Subtitle>) = ResolvedPlaybackCache.Hit(
        sources =
            listOf(
                SourceStream(
                    label = "Nova",
                    stream =
                        ResolvedEmbed(
                            url = "https://cdn.example/Nova.m3u8",
                            headers = emptyMap(),
                            provider = "Nova"
                        ),
                    origin = "https://mirror.example/tv/1/1/1"
                )
            ),
        caption = "S1 E1",
        untried = emptyList(),
        subtitles = subtitles
    )

    private fun applyRefresh(
        key: ResolvedPlaybackCache.Key,
        fetched: List<Subtitle>
    ): List<Subtitle> {
        val existing = ResolvedPlaybackCache.get(key)?.subtitles.orEmpty()
        val merged = mergeSubtitleRefresh(existing, fetched)
        if (merged.isNotEmpty() && merged != existing) {
            ResolvedPlaybackCache.addSubtitles(key, merged)
        }
        return merged
    }

    @Test
    fun cache_hit_without_subtitles_fetches_and_attaches_tracks() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile())
        val key = key()
        ResolvedPlaybackCache.put(key, hit(emptyList()))
        val cached = ResolvedPlaybackCache.get(key)!!
        val initial = cached.subtitles
        assertTrue("a cache hit with no subtitles starts without tracks", initial.isEmpty())

        val refreshed = listOf(track("en"))
        var requested: Pair<Int, Int>? = null
        var applied = initial
        val beforeRevision = ResolvedPlaybackCache.revision.value
        val refresh =
            SubtitleRefresh(this@runBlocking) { season, episode ->
                requested = season to episode
                refreshed
            }

        refresh.refresh(key, 1, 1) { tracks -> applied = applyRefresh(key, tracks) }.join()

        assertEquals(1 to 1, requested)
        assertEquals(refreshed, applied)
        assertEquals(refreshed, ResolvedPlaybackCache.get(key)!!.subtitles)
        assertTrue(
            "attached tracks must bump the revision so the player re-opens",
            ResolvedPlaybackCache.revision.value > beforeRevision
        )
    }

    @Test
    fun cache_hit_with_existing_subtitles_starts_cached_and_updates_on_refresh() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile())
        val key = key()
        val cachedTracks = listOf(track("en"))
        ResolvedPlaybackCache.put(key, hit(cachedTracks))
        val initial = ResolvedPlaybackCache.get(key)!!.subtitles
        assertEquals("cached tracks stay usable immediately", cachedTracks, initial)

        val refreshed = listOf(track("en"), track("es"))
        var applied = initial
        val refresh =
            SubtitleRefresh(this@runBlocking) { _, _ -> refreshed }

        refresh.refresh(key, 1, 1) { tracks -> applied = applyRefresh(key, tracks) }.join()

        assertEquals(refreshed, applied)
        assertEquals(refreshed, ResolvedPlaybackCache.get(key)!!.subtitles)
    }

    @Test
    fun failed_or_empty_refresh_leaves_cached_tracks_untouched() = runBlocking {
        ResolvedPlaybackCache.attach(tempFile())
        val key = key()
        val cachedTracks = listOf(track("en"))
        ResolvedPlaybackCache.put(key, hit(cachedTracks))
        val beforeRevision = ResolvedPlaybackCache.revision.value

        var applied = ResolvedPlaybackCache.get(key)!!.subtitles
        val failing = SubtitleRefresh(this@runBlocking) { _, _ -> throw IOException("offline") }
        failing.refresh(key, 1, 1) { tracks -> applied = applyRefresh(key, tracks) }.join()
        assertEquals(cachedTracks, applied)
        assertEquals(cachedTracks, ResolvedPlaybackCache.get(key)!!.subtitles)
        assertEquals(beforeRevision, ResolvedPlaybackCache.revision.value)

        val empty = SubtitleRefresh(this@runBlocking) { _, _ -> emptyList() }
        empty.refresh(key, 1, 1) { tracks -> applied = applyRefresh(key, tracks) }.join()
        assertEquals(cachedTracks, applied)
        assertEquals(cachedTracks, ResolvedPlaybackCache.get(key)!!.subtitles)
        assertEquals(beforeRevision, ResolvedPlaybackCache.revision.value)

        assertEquals(cachedTracks, mergeSubtitleRefresh(cachedTracks, emptyList()))
        val refreshed = listOf(track("en"), track("fr"))
        assertEquals(refreshed, mergeSubtitleRefresh(cachedTracks, refreshed))
    }

    @Test
    fun concurrent_refresh_requests_share_one_fetch() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var fetches = 0
        val refreshed = listOf(track("en"))
        val refresh =
            SubtitleRefresh(this@runBlocking) { _, _ ->
                fetches++
                gate.await()
                refreshed
            }
        val key = key()

        val first = refresh.load(key, 1, 1)
        val second = refresh.load(key, 1, 1)
        assertSame("an in-flight lookup must be shared", first, second)

        var applied = 0
        val jobOne = refresh.refresh(key, 1, 1) { applied++ }
        val jobTwo = refresh.refresh(key, 1, 1) { applied++ }
        gate.complete(Unit)
        assertEquals(refreshed, first.await())
        jobOne.join()
        jobTwo.join()

        assertEquals("repeated requests must not start a second lookup", 1, fetches)
        assertEquals(2, applied)
    }
}
