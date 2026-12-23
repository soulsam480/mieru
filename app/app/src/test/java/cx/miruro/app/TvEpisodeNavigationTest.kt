package cx.miruro.app

import cx.miruro.app.data.ResolvedStream
import cx.miruro.app.data.StreamOption
import cx.miruro.app.data.embed.episodeCaption
import cx.miruro.app.data.oneshows.EpisodeDirection
import cx.miruro.app.data.oneshows.EpisodeTarget
import cx.miruro.app.data.oneshows.MediaEpisode
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.SeasonInfo
import cx.miruro.app.data.oneshows.adjacentSeasonNumber
import cx.miruro.app.data.oneshows.tvEpisodeNeighbor
import cx.miruro.app.data.oneshows.tvNavigationEnabled
import cx.miruro.app.ui.player.PlayerUiState
import cx.miruro.app.ui.player.ProgressSnapshot
import cx.miruro.app.ui.player.forEpisode
import cx.miruro.app.ui.player.progressSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TV episode neighbours across season boundaries and the in-place episode state reset. */
class TvEpisodeNavigationTest {

    private fun episodes(vararg numbers: Int) = numbers.map { MediaEpisode(number = it) }

    private fun seasons(vararg pairs: Pair<Int, Int>) = pairs.map {
        SeasonInfo(number = it.first, name = "Season ${it.first}", episodeCount = it.second)
    }

    private fun option() = StreamOption(
        track = "embed",
        label = "Main 1",
        stream = ResolvedStream(
            url = "https://cdn.example/a.m3u8",
            mimeHint = "hls",
            headers = emptyMap(),
            subtitles = emptyList(),
            provider = "Main 1",
            server = ""
        )
    )

    @Test
    fun next_and_previous_follow_sorted_episode_numbers_within_a_season() {
        val map = mapOf(1 to episodes(3, 1, 2))

        assertEquals(
            EpisodeTarget(1, 2),
            tvEpisodeNeighbor(emptyList(), map, 1, 1, EpisodeDirection.NEXT)
        )
        assertEquals(
            EpisodeTarget(1, 1),
            tvEpisodeNeighbor(emptyList(), map, 1, 2, EpisodeDirection.PREVIOUS)
        )
        assertEquals(
            EpisodeTarget(1, 3),
            tvEpisodeNeighbor(emptyList(), map, 1, 2, EpisodeDirection.NEXT)
        )
    }

    @Test
    fun first_and_last_episode_hide_missing_controls_without_adjacent_seasons() {
        val map = mapOf(2 to episodes(1, 2))
        val list = seasons(2 to 2)

        assertNull(tvEpisodeNeighbor(list, map, 2, 1, EpisodeDirection.PREVIOUS))
        assertNull(tvEpisodeNeighbor(list, map, 2, 2, EpisodeDirection.NEXT))
    }

    @Test
    fun season_boundary_moves_to_next_first_and_previous_last_when_loaded() {
        val list = seasons(1 to 2, 2 to 3)
        val map = mapOf(1 to episodes(1, 2), 2 to episodes(1, 2, 3))

        assertEquals(
            EpisodeTarget(2, 1),
            tvEpisodeNeighbor(list, map, 1, 2, EpisodeDirection.NEXT)
        )
        assertEquals(
            EpisodeTarget(1, 2),
            tvEpisodeNeighbor(list, map, 2, 1, EpisodeDirection.PREVIOUS)
        )
    }

    @Test
    fun boundary_never_jumps_when_adjacent_season_is_unloaded_or_empty() {
        val list = seasons(1 to 2, 2 to 2)
        val currentOnly = mapOf(1 to episodes(1, 2))

        assertNull(
            "must not jump into a season whose episodes were not loaded",
            tvEpisodeNeighbor(list, currentOnly, 1, 2, EpisodeDirection.NEXT)
        )
        val emptyAdjacent = mapOf(1 to episodes(1, 2), 2 to emptyList<MediaEpisode>())
        assertNull(tvEpisodeNeighbor(list, emptyAdjacent, 1, 2, EpisodeDirection.NEXT))
        assertNull(tvEpisodeNeighbor(list, emptyAdjacent, 2, 1, EpisodeDirection.PREVIOUS))
    }

    @Test
    fun missing_season_or_unknown_episode_has_no_neighbour() {
        val list = seasons(0 to 5, 1 to 2, 2 to 2)

        assertNull(tvEpisodeNeighbor(list, emptyMap(), 1, 1, EpisodeDirection.NEXT))
        assertNull(
            tvEpisodeNeighbor(list, mapOf(1 to episodes(1, 2)), 1, 9, EpisodeDirection.NEXT)
        )
        assertNull(
            "specials are not a regular previous season",
            adjacentSeasonNumber(list, 1, EpisodeDirection.PREVIOUS)
        )
        assertEquals(2, adjacentSeasonNumber(list, 1, EpisodeDirection.NEXT))
    }

    @Test
    fun movies_and_anime_have_no_tv_navigation() {
        assertTrue(tvNavigationEnabled(MediaKind.TV.name, embedPlayback = true))
        assertFalse(tvNavigationEnabled(MediaKind.MOVIE.name, embedPlayback = true))
        assertFalse(tvNavigationEnabled(MediaKind.ANIME.name, embedPlayback = true))
        assertFalse(tvNavigationEnabled(MediaKind.TV.name, embedPlayback = false))

        val movie =
            PlayerUiState(
                episode = 1,
                season = 0,
                kind = MediaKind.MOVIE.name,
                mediaId = "movie",
                embedPlayback = true,
                loading = false
            )
        assertFalse(movie.isTvEmbed)
        assertNull(movie.nextTarget)
        assertNull(movie.previousTarget)
    }

    @Test
    fun captions_label_tv_episodes_and_movies() {
        assertEquals("S2 E1", episodeCaption(MediaKind.TV.name, 2, 1))
        assertEquals("Movie", episodeCaption(MediaKind.MOVIE.name, 0, 1))
    }

    @Test
    fun episode_switch_resets_episode_state_and_preserves_show_metadata() {
        val before =
            PlayerUiState(
                episode = 2,
                season = 1,
                kind = MediaKind.TV.name,
                mediaId = "show",
                title = "Show",
                caption = "S1 E2",
                poster = "poster",
                embedPlayback = true,
                previousTarget = EpisodeTarget(1, 1),
                nextTarget = EpisodeTarget(2, 1),
                options = listOf(option()),
                pendingSources = listOf("Main 1"),
                unavailableSources = listOf("Main 2"),
                selected = 1,
                loading = false,
                subtitleRevision = 2,
                reopenRevision = 1,
                autoSelect = 0,
                sourceNotice = "notice"
            )

        val after = before.forEpisode(EpisodeTarget(2, 1), "S2 E1", startMs = 4200L)

        assertEquals("show", after.mediaId)
        assertEquals("Show", after.title)
        assertEquals("poster", after.poster)
        assertTrue(after.embedPlayback)
        assertEquals(2, after.season)
        assertEquals(1, after.episode)
        assertEquals("S2 E1", after.caption)
        assertEquals(4200L, after.startPositionMs)
        assertTrue(after.options.isEmpty())
        assertEquals(0, after.selected)
        assertTrue(after.loading)
        assertNull(after.error)
        assertTrue(after.pendingSources.isEmpty())
        assertTrue(after.unavailableSources.isEmpty())
        assertEquals(0, after.subtitleRevision)
        assertEquals(0, after.reopenRevision)
        assertNull(after.autoSelect)
        assertNull(after.sourceNotice)
        assertNull(after.previousTarget)
        assertNull(after.nextTarget)
        assertEquals("TV|show|2|1", after.playbackKey)
    }

    @Test
    fun progress_snapshot_keeps_the_outgoing_episode_before_switch() {
        val outgoing =
            PlayerUiState(
                episode = 7,
                season = 3,
                kind = MediaKind.TV.name,
                mediaId = "show",
                title = "Show",
                poster = "poster",
                embedPlayback = true
            )
        val snapshot = outgoing.progressSnapshot()
        assertEquals(ProgressSnapshot("show", "Show", "poster", 3, 7, "TV"), snapshot)

        outgoing.forEpisode(EpisodeTarget(4, 1), "S4 E1", startMs = 0L)
        assertEquals(
            "saving the outgoing episode must capture its own season/episode",
            snapshot,
            outgoing.progressSnapshot()
        )
    }
}
