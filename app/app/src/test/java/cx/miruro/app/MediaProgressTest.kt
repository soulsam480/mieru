package cx.miruro.app

import cx.miruro.app.data.PersistResult
import cx.miruro.app.data.ProgressStore
import cx.miruro.app.data.ProgressWrite
import cx.miruro.app.ui.player.ProgressSnapshot
import cx.miruro.app.ui.player.promoteOpenedEpisode
import java.io.File
import java.nio.file.Files
import java.util.Collections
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

    private suspend fun ProgressStore.save(
        animeId: String,
        title: String,
        cover: String? = null,
        episode: Int,
        positionMs: Long,
        durationMs: Long,
        season: Int = 0,
        kind: String = "ANIME"
    ) {
        val result =
            record(
                animeId = animeId,
                title = title,
                cover = cover,
                episode = episode,
                positionMs = positionMs,
                durationMs = durationMs,
                season = season,
                kind = kind
            )
                .await()
        assertEquals(PersistResult.Success, result)
    }

    @Test
    fun seasons_get_their_own_position() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.save(
            "5920",
            "The Mentalist",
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
        store.save("abc", "Show", episode = 5, positionMs = 1_000, durationMs = 9_000)

        // Reopening reads the same progress, so existing installs keep their resume positions.
        assertEquals(1_000, ProgressStore(file).positionOf("abc", 5))
    }

    @Test
    fun season_aware_lookup_and_legacy_keys_stay_compatible() = runBlocking {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        store.save(
            "tv-1",
            "Show",
            episode = 2,
            positionMs = 9_000,
            durationMs = 0,
            season = 2,
            kind = "TV"
        )
        store.save("abc", "Anime", episode = 5, positionMs = 1_000, durationMs = 9_000)

        assertEquals(9_000, store.positionOf("TV", "tv-1", 2, 2))
        assertEquals(9_000L, store.progressOf("TV", "tv-1", 2, 2)?.positionMs)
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
    fun movie_and_tv_with_the_same_media_id_keep_separate_progress_and_cards() = runBlocking {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        store.save(
            "1396",
            "Movie",
            episode = 1,
            positionMs = 4_000,
            durationMs = 10_000,
            kind = "MOVIE"
        )
        store.save(
            "1396",
            "Show",
            episode = 2,
            positionMs = 7_000,
            durationMs = 10_000,
            season = 1,
            kind = "TV"
        )

        val movie = store.continueWatching("MOVIE").single()
        assertEquals(1, movie.episode)
        assertEquals(0, movie.season)
        assertEquals(4_000, movie.positionMs)
        assertEquals(4_000, store.positionOf("MOVIE", "1396", 0, 1))

        val tv = store.continueWatching("TV").single()
        assertEquals(2, tv.episode)
        assertEquals(1, tv.season)
        assertEquals(7_000, tv.positionMs)
        assertEquals(7_000, store.positionOf("TV", "1396", 1, 2))

        val reloaded = ProgressStore(file)
        assertEquals(4_000, reloaded.positionOf("MOVIE", "1396", 0, 1))
        assertEquals(7_000, reloaded.positionOf("TV", "1396", 1, 2))
        assertEquals(1, reloaded.continueWatching("MOVIE").single().episode)
        assertEquals(2, reloaded.continueWatching("TV").single().episode)
    }

    @Test
    fun media_ids_with_colons_do_not_steal_each_others_episodes() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.save("abc", "Show A", episode = 3, positionMs = 3_000, durationMs = 10_000)
        store.save("abc:1", "Show B", episode = 5, positionMs = 9_000, durationMs = 10_000)

        val items = store.continueWatching("ANIME").associateBy { it.title }
        val showA = items.getValue("Show A")
        assertEquals(3, showA.episode)
        assertEquals(0, showA.season)
        assertEquals(3_000, showA.positionMs)
        val showB = items.getValue("Show B")
        assertEquals(5, showB.episode)
        assertEquals(0, showB.season)
        assertEquals(9_000, showB.positionMs)

        assertEquals(3_000, store.positionOf("ANIME", "abc", 0, 3))
        assertEquals(9_000, store.positionOf("ANIME", "abc:1", 0, 5))
        assertEquals(0, store.positionOf("ANIME", "abc", 0, 5))
    }

    @Test
    fun legacy_episode_keys_migrate_and_stay_readable() = runBlocking {
        val file = tempFile("progress.json")
        val legacy =
            "{\"episodes\":{" +
                "\"abc:5\":{\"positionMs\":1000,\"durationMs\":9000,\"updatedAt\":1}," +
                "\"5920:2:1\":{\"positionMs\":60000,\"durationMs\":600000,\"updatedAt\":2}," +
                "\"orphan:7\":{\"positionMs\":7000,\"durationMs\":0,\"updatedAt\":3}," +
                "\"legacy-tv:2:3\":{\"positionMs\":8000,\"durationMs\":0,\"updatedAt\":4}}," +
                "\"recents\":{" +
                "\"abc\":{\"animeId\":\"abc\",\"title\":\"Old Anime\",\"episode\":5," +
                "\"positionMs\":1000,\"durationMs\":9000,\"updatedAt\":1}," +
                "\"TV:5920\":{\"animeId\":\"5920\",\"title\":\"Old Show\",\"episode\":1," +
                "\"season\":2,\"positionMs\":60000,\"durationMs\":600000,\"updatedAt\":2," +
                "\"kind\":\"TV\"}}}"
        file.writeText(legacy)

        val store = ProgressStore(file)
        assertEquals(1_000, store.positionOf("ANIME", "abc", 0, 5))
        assertEquals(1_000, store.positionOf("abc", 5))
        assertEquals(60_000, store.positionOf("TV", "5920", 2, 1))
        assertEquals(60_000, store.positionOf("5920", 2, 1))
        assertEquals(7_000, store.positionOf("ANIME", "orphan", 0, 7))
        assertEquals(7_000, store.positionOf("orphan", 7))
        assertEquals(8_000, store.positionOf("TV", "legacy-tv", 2, 3))
        assertEquals(8_000, store.positionOf("legacy-tv", 2, 3))
        assertEquals(0, store.positionOf("MOVIE", "legacy-tv", 2, 3))

        val animeCard = store.continueWatching("ANIME").first { it.title == "Old Anime" }
        assertEquals(5, animeCard.episode)
        assertEquals(1_000, animeCard.positionMs)
        val tvCard = store.continueWatching("TV").single()
        assertEquals(2, tvCard.season)
        assertEquals(1, tvCard.episode)
        assertEquals(60_000, tvCard.positionMs)

        store.save("abc", "Old Anime", episode = 6, positionMs = 2_000, durationMs = 9_000)
        val reloaded = ProgressStore(file)
        assertEquals(1_000, reloaded.positionOf("ANIME", "abc", 0, 5))
        assertEquals(2_000, reloaded.positionOf("ANIME", "abc", 0, 6))
        assertEquals(60_000, reloaded.positionOf("TV", "5920", 2, 1))
        assertEquals(7_000, reloaded.positionOf("ANIME", "orphan", 0, 7))
        assertEquals(8_000, reloaded.positionOf("TV", "legacy-tv", 2, 3))
        assertTrue(file.readText().contains("\"v2:"))
    }

    @Test
    fun recently_watched_includes_finished_titles_newest_first() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.save(
            "tv-1",
            "Finished Show",
            episode = 1,
            positionMs = 9_600,
            durationMs = 10_000,
            season = 1,
            kind = "TV"
        )
        store.save(
            "tv-2",
            "Latest Show",
            episode = 1,
            positionMs = 2_000,
            durationMs = 10_000,
            season = 1,
            kind = "TV"
        )

        assertEquals(listOf("Latest Show"), store.continueWatching("TV").map { it.title })
        val recent = store.recentlyWatched("TV")
        assertEquals(listOf("Latest Show", "Finished Show"), recent.map { it.title })
        assertEquals("tv-2", recent.first().animeId)
    }

    @Test
    fun recently_watched_filters_by_kind_and_honors_limit() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.save("anime-1", "Anime", episode = 1, positionMs = 1_000, durationMs = 9_000)
        store.save(
            "movie-1",
            "Film",
            episode = 1,
            positionMs = 2_000,
            durationMs = 9_000,
            kind = "MOVIE"
        )
        store.save(
            "tv-1",
            "Show One",
            episode = 1,
            positionMs = 3_000,
            durationMs = 9_000,
            season = 1,
            kind = "TV"
        )
        store.save(
            "tv-2",
            "Show Two",
            episode = 1,
            positionMs = 4_000,
            durationMs = 9_000,
            season = 1,
            kind = "TV"
        )

        assertEquals(listOf("Film"), store.recentlyWatched("MOVIE").map { it.title })
        assertEquals(listOf("Show Two", "Show One"), store.recentlyWatched("TV").map { it.title })
        assertEquals(listOf("Show Two"), store.recentlyWatched("TV", limit = 1).map { it.title })
        assertEquals(listOf("Anime"), store.recentlyWatched("ANIME").map { it.title })
    }

    @Test
    fun continue_watching_is_split_by_section() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.save("anime-1", "Anime", episode = 1, positionMs = 1_000, durationMs = 9_000)
        store.save(
            "movie-1",
            "Film",
            episode = 1,
            positionMs = 2_000,
            durationMs = 9_000,
            kind = "MOVIE"
        )
        store.save(
            "tv-1",
            "Show",
            episode = 1,
            positionMs = 3_000,
            durationMs = 9_000,
            season = 1,
            kind = "TV"
        )

        assertEquals(listOf("Anime"), store.continueWatching("ANIME").map { it.title })
        assertEquals(listOf("Film"), store.continueWatching("MOVIE").map { it.title })
        assertEquals(listOf("Show"), store.continueWatching("TV").map { it.title })
    }

    @Test
    fun watching_an_earlier_episode_moves_the_pointer_and_recency_backwards() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.save(
            "tv-1",
            "Show",
            episode = 4,
            positionMs = 5_000,
            durationMs = 9_000,
            season = 2,
            kind = "TV"
        )
        store.save(
            "tv-2",
            "Other",
            episode = 1,
            positionMs = 2_000,
            durationMs = 9_000,
            season = 1,
            kind = "TV"
        )
        store.save(
            "tv-1",
            "Show",
            episode = 2,
            positionMs = 1_000,
            durationMs = 9_000,
            season = 1,
            kind = "TV"
        )

        val items = store.continueWatching("TV")
        assertEquals(listOf("Show", "Other"), items.map { it.title })
        val item = items.first()
        assertEquals(1, item.season)
        assertEquals(2, item.episode)
        assertEquals(1_000, item.positionMs)
    }

    @Test
    fun a_finished_episode_does_not_hide_another_unfinished_episode() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.save(
            "tv-1",
            "Show",
            episode = 1,
            positionMs = 4_000,
            durationMs = 10_000,
            season = 1,
            kind = "TV"
        )
        store.save(
            "tv-1",
            "Show",
            episode = 2,
            positionMs = 9_800,
            durationMs = 10_000,
            season = 1,
            kind = "TV"
        )

        val item = store.continueWatching("TV").single()
        assertEquals(1, item.episode)
        assertEquals(4_000, item.positionMs)
        assertEquals(10_000, item.durationMs)
    }

    @Test
    fun a_finished_tv_episode_with_no_other_unfinished_progress_leaves_the_row() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.save(
            "tv-1",
            "Show",
            episode = 3,
            positionMs = 9_600,
            durationMs = 10_000,
            season = 1,
            kind = "TV"
        )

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

        store.save("abc", "Old Show", episode = 3, positionMs = 2_000, durationMs = 9_000)

        // One card, not a stale one next to the new one.
        val items = store.continueWatching()
        assertEquals(1, items.size)
        assertEquals(3, items.single().episode)
    }

    @Test
    fun a_finished_movie_leaves_the_row() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.save(
            "movie-1",
            "Film",
            episode = 1,
            positionMs = 9_500,
            durationMs = 10_000,
            kind = "MOVIE"
        )

        assertTrue(store.continueWatching("MOVIE").isEmpty())
    }

    @Test
    fun tv_continue_watching_survives_process_recreation_from_disk() = runBlocking {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        store.save(
            "tv-1",
            "Show",
            episode = 2,
            positionMs = 7_000,
            durationMs = 0,
            season = 1,
            kind = "TV"
        )

        val recreated = ProgressStore(file)
        assertEquals(0, recreated.revision.value)
        val item = recreated.continueWatching("TV").single()
        assertEquals(2, item.episode)
        assertEquals(7_000, item.positionMs)
    }

    @Test
    fun unknown_duration_progress_is_persisted_and_resumable_without_a_percentage() = runBlocking {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        store.save(
            "tv-1",
            "Show",
            episode = 3,
            positionMs = 42_000,
            durationMs = 0,
            season = 2,
            kind = "TV"
        )

        val saved = store.progressOf("TV", "tv-1", 2, 3)!!
        assertEquals(42_000, saved.positionMs)
        assertEquals(0L, saved.durationMs)
        assertEquals(0f, saved.fraction, 0f)

        val item = store.continueWatching("TV").single()
        assertEquals(3, item.episode)
        assertEquals(42_000, item.positionMs)
        assertEquals(0L, item.durationMs)
        assertEquals(42_000, ProgressStore(file).positionOf("TV", "tv-1", 2, 3))
    }

    @Test
    fun position_is_clamped_only_when_duration_is_known_and_positive() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.save(
            "tv-1",
            "Show",
            episode = 3,
            positionMs = 65_000,
            durationMs = 60_000,
            season = 1,
            kind = "TV"
        )
        store.save(
            "tv-2",
            "Show",
            episode = 1,
            positionMs = 65_000,
            durationMs = 0,
            season = 1,
            kind = "TV"
        )

        assertEquals(60_000, store.positionOf("TV", "tv-1", 1, 3))
        assertEquals(65_000, store.positionOf("TV", "tv-2", 1, 1))
    }

    @Test
    fun concurrent_records_are_serialized_to_memory_and_disk() = runBlocking {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        val start = CountDownLatch(1)
        val failures = Collections.synchronizedList(mutableListOf<PersistResult>())
        val threads = (1..24).map { i ->
            thread(start = true) {
                start.await()
                runBlocking {
                    val result =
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
                            .await()
                    if (result != PersistResult.Success) failures += result
                }
            }
        }
        start.countDown()
        threads.forEach { it.join() }

        assertTrue("unexpected failed writes: $failures", failures.isEmpty())
        assertEquals(PersistResult.Success, store.awaitPersistence())
        val reloaded = ProgressStore(file)
        for (i in 1..24) {
            assertEquals(1_000L + i, reloaded.positionOf("TV", "tv-${i % 6}", 1, i))
        }
        assertEquals(store.snapshot().episodes, reloaded.snapshot().episodes)
        assertEquals(store.snapshot().recents, reloaded.snapshot().recents)
    }

    @Test
    fun a_cancelled_caller_does_not_drop_a_submitted_save() = runBlocking {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        var write: ProgressWrite? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val job =
            scope.launch {
                write =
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
        assertEquals(PersistResult.Success, write!!.await())

        val item = ProgressStore(file).continueWatching("TV").single()
        assertEquals(4, item.episode)
        assertEquals(2, item.season)
        assertEquals(15_000, item.positionMs)
    }

    @Test
    fun persist_failures_are_observable_and_retryable() = runBlocking {
        val target = File(Files.createTempDirectory("progress").toFile(), "progress.json")
        assertTrue(target.mkdir())
        val store = ProgressStore(target)

        val failed =
            store.record(
                "tv-1",
                "Show",
                null,
                episode = 1,
                positionMs = 5_000,
                durationMs = 0,
                season = 1,
                kind = "TV"
            )
                .await()
        assertTrue(failed is PersistResult.Failure)
        assertTrue(store.persistError.value != null)
        assertEquals(0, store.revision.value)
        // Memory stays usable even though the disk write failed.
        assertEquals(5_000, store.positionOf("TV", "tv-1", 1, 1))

        assertTrue(target.delete())
        assertEquals(PersistResult.Success, store.retryPersist().await())
        assertNull(store.persistError.value)
        assertEquals(1, store.revision.value)
        val reloaded = ProgressStore(target)
        assertEquals(5_000, reloaded.positionOf("TV", "tv-1", 1, 1))
    }

    @Test
    fun opening_a_new_tv_episode_promotes_it_before_the_first_save() = runBlocking {
        val file = tempFile("progress.json")
        val store = ProgressStore(file)
        store.save(
            "tv-1",
            "Show",
            episode = 1,
            positionMs = 59_900,
            durationMs = 60_000,
            season = 1,
            kind = "TV"
        )
        assertTrue(store.continueWatching("TV").isEmpty())

        promoteOpenedEpisode(store, ProgressSnapshot("tv-1", "Show", "poster", 1, 2, "TV"))
        assertEquals(PersistResult.Success, store.awaitPersistence())

        val item = ProgressStore(file).continueWatching("TV").single()
        assertEquals(2, item.episode)
        assertEquals(1, item.season)
        assertEquals(0, item.positionMs)
    }

    @Test
    fun opening_an_in_progress_tv_episode_promotes_it_without_erasing_its_position() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.save(
            "tv-1",
            "Show",
            episode = 2,
            positionMs = 12_000,
            durationMs = 60_000,
            season = 1,
            kind = "TV"
        )
        store.save(
            "tv-1",
            "Show",
            episode = 1,
            positionMs = 4_000,
            durationMs = 60_000,
            season = 1,
            kind = "TV"
        )
        assertEquals(1, store.continueWatching("TV").single().episode)

        promoteOpenedEpisode(store, ProgressSnapshot("tv-1", "Show", "poster", 1, 2, "TV"))
        assertEquals(PersistResult.Success, store.awaitPersistence())

        val item = store.continueWatching("TV").single()
        assertEquals(2, item.episode)
        assertEquals(12_000, item.positionMs)
        assertEquals(60_000, item.durationMs)
        assertEquals(12_000, store.positionOf("TV", "tv-1", 1, 2))
    }
}
