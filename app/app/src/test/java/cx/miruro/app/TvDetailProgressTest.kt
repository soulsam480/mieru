package cx.miruro.app

import cx.miruro.app.data.ProgressStore
import cx.miruro.app.data.oneshows.MediaEpisode
import cx.miruro.app.ui.media.resumeStartMs
import cx.miruro.app.ui.media.watchedByEpisode
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvDetailProgressTest {

    private fun tempFile(name: String) =
        File(Files.createTempDirectory("tv-progress").toFile(), name)

    @Test
    fun tv_detail_rows_use_the_selected_seasons_saved_progress() {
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

        val seasonOne =
            watchedByEpisode(store, "show", 1, listOf(MediaEpisode(1), MediaEpisode(2)))
        assertEquals(setOf(2), seasonOne.keys)
        assertEquals(3_000, seasonOne.getValue(2).positionMs)
        assertEquals(0.3f, seasonOne.getValue(2).fraction, 0.001f)
        assertEquals(3_000, resumeStartMs(seasonOne, 2))
        assertEquals(0L, resumeStartMs(seasonOne, 1))

        val seasonTwo = watchedByEpisode(store, "show", 2, listOf(MediaEpisode(2)))
        assertEquals(8_000, seasonTwo.getValue(2).positionMs)
        assertEquals(0f, seasonTwo.getValue(2).fraction, 0f)
    }

    @Test
    fun tv_detail_has_no_progress_for_another_season_or_missing_episode() {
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

        assertTrue(watchedByEpisode(store, "show", 2, listOf(MediaEpisode(1))).isEmpty())
        assertTrue(watchedByEpisode(store, "show", 1, listOf(MediaEpisode(2))).isEmpty())
        assertTrue(watchedByEpisode(store, "other", 1, listOf(MediaEpisode(1))).isEmpty())
    }
}
