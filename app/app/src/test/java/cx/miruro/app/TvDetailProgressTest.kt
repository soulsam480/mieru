package cx.miruro.app

import cx.miruro.app.data.EpisodeProgress
import cx.miruro.app.data.ProgressStore
import cx.miruro.app.data.oneshows.MediaEpisode
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.ui.media.resumeStartMs
import cx.miruro.app.ui.media.watchedByEpisode
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvDetailProgressTest {

    private fun tempFile(name: String) =
        File(Files.createTempDirectory("tv-progress").toFile(), name)

    @Test
    fun tv_detail_rows_use_the_selected_seasons_saved_progress() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.record(
            "show",
            "Show",
            null,
            episode = 2,
            positionMs = 3_000,
            durationMs = 10_000,
            season = 1,
            kind = "TV"
        )
            .await()
        store.record(
            "show",
            "Show",
            null,
            episode = 2,
            positionMs = 8_000,
            durationMs = 0,
            season = 2,
            kind = "TV"
        )
            .await()

        val seasonOne =
            watchedByEpisode(
                store,
                MediaKind.TV,
                "show",
                1,
                listOf(MediaEpisode(1), MediaEpisode(2))
            )
        assertEquals(setOf(2), seasonOne.keys)
        assertEquals(3_000, seasonOne.getValue(2).positionMs)
        assertEquals(0.3f, seasonOne.getValue(2).fraction, 0.001f)
        assertEquals(3_000, resumeStartMs(seasonOne, 2))
        assertEquals(0L, resumeStartMs(seasonOne, 1))

        val seasonTwo =
            watchedByEpisode(store, MediaKind.TV, "show", 2, listOf(MediaEpisode(2)))
        assertEquals(8_000, seasonTwo.getValue(2).positionMs)
        assertEquals(0f, seasonTwo.getValue(2).fraction, 0f)
        assertEquals(8_000, resumeStartMs(seasonTwo, 2))
    }

    @Test
    fun tv_detail_has_no_progress_for_another_season_or_missing_episode() = runBlocking {
        val store = ProgressStore(tempFile("progress.json"))
        store.record(
            "show",
            "Show",
            null,
            episode = 1,
            positionMs = 2_000,
            durationMs = 10_000,
            season = 1,
            kind = "TV"
        )
            .await()

        assertTrue(
            watchedByEpisode(store, MediaKind.TV, "show", 2, listOf(MediaEpisode(1))).isEmpty()
        )
        assertTrue(
            watchedByEpisode(store, MediaKind.TV, "show", 1, listOf(MediaEpisode(2))).isEmpty()
        )
        assertTrue(
            watchedByEpisode(store, MediaKind.TV, "other", 1, listOf(MediaEpisode(1))).isEmpty()
        )
    }

    @Test
    fun finished_row_resume_starts_over_while_unfinished_and_unknown_duration_resume() {
        assertEquals(
            0L,
            resumeStartMs(
                mapOf(1 to EpisodeProgress(positionMs = 59_900, durationMs = 60_000)),
                1
            )
        )
        assertEquals(
            0L,
            resumeStartMs(
                mapOf(1 to EpisodeProgress(positionMs = 9_500, durationMs = 10_000)),
                1
            )
        )
        assertEquals(
            9_499L,
            resumeStartMs(
                mapOf(1 to EpisodeProgress(positionMs = 9_499, durationMs = 10_000)),
                1
            )
        )
        assertEquals(
            3_000L,
            resumeStartMs(
                mapOf(1 to EpisodeProgress(positionMs = 3_000, durationMs = 10_000)),
                1
            )
        )
        assertEquals(
            8_000L,
            resumeStartMs(
                mapOf(1 to EpisodeProgress(positionMs = 8_000, durationMs = 0)),
                1
            )
        )
        assertEquals(0L, resumeStartMs(emptyMap(), 1))
    }
}
