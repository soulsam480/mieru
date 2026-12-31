package cx.miruro.app

import cx.miruro.app.data.Episode
import cx.miruro.app.data.EpisodeProgress
import cx.miruro.app.data.oneshows.MediaDetail
import cx.miruro.app.data.oneshows.MediaEpisode
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.SeasonInfo
import cx.miruro.app.ui.detail.DetailUiState
import cx.miruro.app.ui.detail.progressPercent
import cx.miruro.app.ui.detail.runtimeHoursMinutes
import cx.miruro.app.ui.list.animeFormatLabel
import cx.miruro.app.ui.list.animeScoreText
import cx.miruro.app.ui.media.ShowDetailUiState
import cx.miruro.app.ui.media.TvPlayTarget
import cx.miruro.app.ui.media.tvPlayLabel
import cx.miruro.app.ui.media.tvPlayTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Slate detail logic: ascending render order, TV resume target and metadata formatting. */
class DetailRedesignLogicTest {

    private fun progress(positionMs: Long, durationMs: Long) =
        EpisodeProgress(positionMs = positionMs, durationMs = durationMs)

    private val seasons =
        listOf(
            SeasonInfo(number = 0, name = "Specials", episodeCount = 4),
            SeasonInfo(number = 1, name = "Season 1", episodeCount = 2),
            SeasonInfo(number = 2, name = "Season 2", episodeCount = 3)
        )

    private fun target(
        saved: Map<Int, Map<Int, EpisodeProgress>>,
        selectedEpisodes: List<MediaEpisode> = emptyList(),
        seasonList: List<SeasonInfo> = seasons
    ): TvPlayTarget = tvPlayTarget(
        seasons = seasonList,
        selectedSeason = 1,
        selectedEpisodes = selectedEpisodes,
        progressOf = { season, episode -> saved[season]?.get(episode) }
    )

    @Test
    fun tv_play_target_resumes_the_first_unfinished_episode_across_seasons() {
        val saved =
            mapOf(
                1 to mapOf(1 to progress(10_000, 10_000), 2 to progress(3_000, 10_000)),
                2 to mapOf(1 to progress(5_000, 10_000))
            )
        assertEquals(
            TvPlayTarget(season = 1, episode = 2, startMs = 3_000, hasProgress = true),
            target(saved)
        )

        val laterOnly = mapOf(2 to mapOf(3 to progress(4_000, 10_000)))
        assertEquals(
            TvPlayTarget(season = 2, episode = 3, startMs = 4_000, hasProgress = true),
            target(laterOnly)
        )
    }

    @Test
    fun tv_play_target_falls_back_to_season_one_episode_one() {
        assertEquals(TvPlayTarget(season = 1, episode = 1, startMs = 0), target(emptyMap()))

        val finished = mapOf(1 to mapOf(1 to progress(9_800, 10_000)))
        assertEquals(TvPlayTarget(season = 1, episode = 1, startMs = 0), target(finished))

        assertEquals(
            TvPlayTarget(season = 1, episode = 1, startMs = 0),
            target(emptyMap(), seasonList = emptyList())
        )
    }

    @Test
    fun tv_play_target_uses_loaded_episodes_for_the_selected_season() {
        val saved = mapOf(1 to mapOf(2 to progress(1_000, 10_000)))
        val loaded = listOf(MediaEpisode(number = 1), MediaEpisode(number = 3))
        assertEquals(
            TvPlayTarget(season = 1, episode = 1, startMs = 0),
            target(saved, selectedEpisodes = loaded)
        )
    }

    @Test
    fun tv_play_label_switches_on_saved_progress() {
        assertEquals(
            "Continue EP 2",
            tvPlayLabel(TvPlayTarget(season = 1, episode = 2, startMs = 3_000, hasProgress = true))
        )
        assertEquals(
            "Watch EP 1",
            tvPlayLabel(TvPlayTarget(season = 1, episode = 1, startMs = 0))
        )
    }

    @Test
    fun detail_states_render_ascending_while_display_order_stays_newest_first() {
        val anime =
            DetailUiState(
                episodes =
                    listOf(
                        Episode(episodeNumber = 3.0),
                        Episode(episodeNumber = 1.0),
                        Episode(episodeNumber = 2.0)
                    )
            )
        assertEquals(listOf(3, 2, 1), anime.displayEpisodes.map { it.number })
        assertEquals(listOf(1, 2, 3), anime.ascendingEpisodes.map { it.number })

        val tv =
            ShowDetailUiState(
                detail = MediaDetail(id = "show", kind = MediaKind.TV, title = "Show"),
                episodes =
                    listOf(
                        MediaEpisode(number = 2),
                        MediaEpisode(number = 3),
                        MediaEpisode(number = 1)
                    )
            )
        assertEquals(listOf(3, 2, 1), tv.displayEpisodes.map { it.number })
        assertEquals(listOf(1, 2, 3), tv.ascendingEpisodes.map { it.number })
    }

    @Test
    fun slate_detail_formatting_matches_the_design_labels() {
        assertEquals("TV", animeFormatLabel("TV"))
        assertEquals("TV", animeFormatLabel("TV_SHORT"))
        assertEquals("Movie", animeFormatLabel("MOVIE"))
        assertEquals("Special", animeFormatLabel("SPECIAL"))
        assertNull(animeFormatLabel(null))

        assertEquals("★ 8.5", animeScoreText(85))
        assertNull(animeScoreText(0))
        assertNull(animeScoreText(null))

        assertEquals("2h 46m", runtimeHoursMinutes(166))
        assertEquals("2h", runtimeHoursMinutes(120))
        assertEquals("46m", runtimeHoursMinutes(46))
        assertNull(runtimeHoursMinutes(0))

        assertEquals(62, progressPercent(0.62f))
        assertEquals(55, progressPercent(0.55f))
        assertNull(progressPercent(0.01f))
        assertNull(progressPercent(null))
    }
}
