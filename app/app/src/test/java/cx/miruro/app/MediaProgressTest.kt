package cx.miruro.app

import cx.miruro.app.data.ProgressStore
import cx.miruro.app.ui.player.ProgressSnapshot
import cx.miruro.app.ui.player.promoteOpenedEpisode
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaProgressTest {

    private fun tempFile(name: String) = File(Files.createTempDirectory("progress").toFile(), name)

    @Test
    fun seasons_get_their_own_position() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.record(
            "5920",
            "The Mentalist",
            null,
            episode = 1,
            positionMs = 60_000,
            durationMs = 600_000,
            season = 2,
            kind = "TV"
        )

        assertEquals(60_000, store.positionOf("5920", 2, 1))
        // A different season is a different episode, not the same one.
        assertEquals(0, store.positionOf("5920", 3, 1))
    }

    @Test
    fun anime_positions_keep_their_old_key() = runBlocking {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        store.record("abc", "Show", null, episode = 5, positionMs = 1_000, durationMs = 9_000)

        // Reopening reads the same file, so the key format did not change under existing installs.
        assertEquals(1_000, ProgressStore(file).positionOf("abc", 5))
    }

    @Test
    fun season_aware_lookup_and_legacy_keys_stay_compatible() {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        store.record(
            "tv-1",
            "Show",
            null,
            episode = 2,
            positionMs = 9_000,
            durationMs = 0,
            season = 2,
            kind = "TV"
        )
        store.record("abc", "Anime", null, episode = 5, positionMs = 1_000, durationMs = 9_000)

        assertEquals(9_000, store.positionOf("tv-1", 2, 2))
        assertEquals(9_000L, store.progressOf("tv-1", 2, 2)?.positionMs)
        assertEquals(0, store.positionOf("tv-1", 0, 2))
        assertNull(store.progressOf("tv-1", 0, 2))

        val reloaded = ProgressStore(file)
        assertEquals(1_000, reloaded.positionOf("abc", 0, 5))
        assertEquals(1_000, reloaded.positionOf("abc", 5))
        assertEquals(1_000L, reloaded.progressOf("abc", 0, 5)?.positionMs)
        assertEquals(1_000L, reloaded.progressOf("abc", 5)?.positionMs)
        assertEquals(9_000, reloaded.positionOf("tv-1", 2, 2))
    }

    @Test
    fun continue_watching_is_split_by_section() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.record("anime-1", "Anime", null, 1, 1_000, 9_000)
        store.record("movie-1", "Film", null, 1, 2_000, 9_000, kind = "MOVIE")
        store.record("tv-1", "Show", null, 1, 3_000, 9_000, season = 1, kind = "TV")

        assertEquals(listOf("Anime"), store.continueWatching("ANIME").map { it.title })
        assertEquals(listOf("Film"), store.continueWatching("MOVIE").map { it.title })
        assertEquals(listOf("Show"), store.continueWatching("TV").map { it.title })
    }

    @Test
    fun watching_an_earlier_episode_moves_the_pointer_and_recency_backwards() {
        val store = ProgressStore(tempFile("progress.json"))
        store.record("tv-1", "Show", null, 4, 5_000, 9_000, season = 2, kind = "TV")
        store.record("tv-2", "Other", null, 1, 2_000, 9_000, season = 1, kind = "TV")
        store.record("tv-1", "Show", null, 2, 1_000, 9_000, season = 1, kind = "TV")

        val items = store.continueWatching("TV")
        assertEquals(listOf("Show", "Other"), items.map { it.title })
        val item = items.first()
        assertEquals(1, item.season)
        assertEquals(2, item.episode)
        assertEquals(1_000, item.positionMs)
    }

    @Test
    fun a_finished_episode_does_not_hide_another_unfinished_episode() {
        val store = ProgressStore(tempFile("progress.json"))
        store.record("tv-1", "Show", null, 1, 4_000, 10_000, season = 1, kind = "TV")
        store.record("tv-1", "Show", null, 2, 9_800, 10_000, season = 1, kind = "TV")

        val item = store.continueWatching("TV").single()
        assertEquals(1, item.episode)
        assertEquals(4_000, item.positionMs)
        assertEquals(10_000, item.durationMs)
    }

    @Test
    fun a_finished_tv_episode_with_no_other_unfinished_progress_leaves_the_row() {
        val store = ProgressStore(tempFile("progress.json"))
        store.record("tv-1", "Show", null, 3, 9_600, 10_000, season = 1, kind = "TV")

        assertTrue(store.continueWatching("TV").isEmpty())
    }

    @Test
    fun recents_written_before_sections_existed_are_re_keyed() = runBlocking {
        val file = tempFile("progress.json")
        // The shape the previous release wrote: recents keyed by media id, no kind, no season.
        val legacy =
            "{\"episodes\":{},\"recents\":{\"abc\":{\"animeId\":\"abc\"," +
                "\"title\":\"Old Show\",\"episode\":2,\"positionMs\":1000," +
                "\"durationMs\":9000,\"updatedAt\":1}}}"
        file.writeText(legacy)

        val store = ProgressStore(file)
        assertEquals(1, store.continueWatching().size)

        store.record("abc", "Old Show", null, episode = 3, positionMs = 2_000, durationMs = 9_000)

        // One card, not a stale one next to the new one.
        val items = store.continueWatching()
        assertEquals(1, items.size)
        assertEquals(3, items.single().episode)
    }

    @Test
    fun a_finished_movie_leaves_the_row() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.record("movie-1", "Film", null, 1, 9_500, 10_000, kind = "MOVIE")

        assertTrue(store.continueWatching("MOVIE").isEmpty())
    }

    @Test
    fun tv_continue_watching_survives_process_recreation_from_disk() {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        store.record("tv-1", "Show", null, 2, 7_000, 0, season = 1, kind = "TV")

        val recreated = ProgressStore(file)
        assertEquals(0, recreated.revision.value)
        val item = recreated.continueWatching("TV").single()
        assertEquals(2, item.episode)
        assertEquals(7_000, item.positionMs)
    }

    @Test
    fun unknown_duration_progress_is_persisted_and_resumable_without_a_percentage() {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        store.record("tv-1", "Show", null, 3, 42_000, 0, season = 2, kind = "TV")

        val saved = store.progressOf("tv-1", 2, 3)!!
        assertEquals(42_000, saved.positionMs)
        assertEquals(0L, saved.durationMs)
        assertEquals(0f, saved.fraction, 0f)

        val item = store.continueWatching("TV").single()
        assertEquals(3, item.episode)
        assertEquals(42_000, item.positionMs)
        assertEquals(0L, item.durationMs)
        assertEquals(42_000, ProgressStore(file).positionOf("tv-1", 2, 3))
    }

    @Test
    fun position_is_clamped_only_when_duration_is_known_and_positive() {
        val store = ProgressStore(tempFile("progress.json"))
        store.record("tv-1", "Show", null, 3, 65_000, 60_000, season = 1, kind = "TV")
        store.record("tv-2", "Show", null, 1, 65_000, 0, season = 1, kind = "TV")

        assertEquals(60_000, store.positionOf("tv-1", 1, 3))
        assertEquals(65_000, store.positionOf("tv-2", 1, 1))
    }

    @Test
    fun concurrent_records_are_serialized_to_memory_and_disk() {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        val start = CountDownLatch(1)
        val threads = (1..24).map { i ->
            thread(start = true) {
                start.await()
                store.record(
                    animeId = "tv-${i % 6}",
                    title = "Show ${i % 6}",
                    cover = null,
                    episode = i,
                    positionMs = 1_000L + i,
                    durationMs = 60_000,
                    season = 1,
                    kind = "TV"
                )
            }
        }
        start.countDown()
        threads.forEach { it.join() }

        val reloaded = ProgressStore(file)
        for (i in 1..24) {
            assertEquals(1_000L + i, reloaded.positionOf("tv-${i % 6}", 1, i))
        }
        assertEquals(store.snapshot().episodes, reloaded.snapshot().episodes)
        assertEquals(store.snapshot().recents, reloaded.snapshot().recents)
    }

    @Test
    fun a_cancelled_caller_does_not_drop_a_submitted_save() {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val job =
            scope.launch {
                store.record(
                    "tv-1",
                    "Show",
                    null,
                    episode = 4,
                    positionMs = 15_000,
                    durationMs = 0,
                    season = 2,
                    kind = "TV"
                )
                cancel()
            }
        assertTrue(job.isCancelled)

        val item = ProgressStore(file).continueWatching("TV").single()
        assertEquals(4, item.episode)
        assertEquals(2, item.season)
        assertEquals(15_000, item.positionMs)
    }

    @Test
    fun opening_a_new_tv_episode_promotes_it_before_the_first_save() {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        store.record("tv-1", "Show", null, 1, 59_900, 60_000, season = 1, kind = "TV")
        assertTrue(store.continueWatching("TV").isEmpty())

        promoteOpenedEpisode(store, ProgressSnapshot("tv-1", "Show", "poster", 1, 2, "TV"))

        val item = ProgressStore(file).continueWatching("TV").single()
        assertEquals(2, item.episode)
        assertEquals(1, item.season)
        assertEquals(0, item.positionMs)
    }

    @Test
    fun opening_an_in_progress_tv_episode_promotes_it_without_erasing_its_position() {
        val store = ProgressStore(tempFile("progress.json"))
        store.record("tv-1", "Show", null, 2, 12_000, 60_000, season = 1, kind = "TV")
        store.record("tv-1", "Show", null, 1, 4_000, 60_000, season = 1, kind = "TV")
        assertEquals(1, store.continueWatching("TV").single().episode)

        promoteOpenedEpisode(store, ProgressSnapshot("tv-1", "Show", "poster", 1, 2, "TV"))

        val item = store.continueWatching("TV").single()
        assertEquals(2, item.episode)
        assertEquals(12_000, item.positionMs)
        assertEquals(60_000, item.durationMs)
        assertEquals(12_000, store.positionOf("tv-1", 1, 2))
    }
}
