package cx.miruro.app

import cx.miruro.app.data.Episode
import cx.miruro.app.data.EpisodeProgress
import cx.miruro.app.data.StreamOption
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.asStream
import cx.miruro.app.data.nextEpisodeNumber
import cx.miruro.app.data.oneshows.EpisodeDirection
import cx.miruro.app.data.oneshows.EpisodeTarget
import cx.miruro.app.data.oneshows.MediaDetail
import cx.miruro.app.data.oneshows.MediaEpisode
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.SeasonInfo
import cx.miruro.app.data.oneshows.tvEpisodeNeighbor
import cx.miruro.app.data.previousEpisodeNumber
import cx.miruro.app.data.regularEpisodes
import cx.miruro.app.ui.detail.DetailUiState
import cx.miruro.app.ui.media.ShowDetailUiState
import cx.miruro.app.ui.player.PlayerUiState
import cx.miruro.app.ui.player.hasNextPlaybackEpisode
import cx.miruro.app.ui.player.hasPreviousPlaybackEpisode
import cx.miruro.app.ui.player.startingUpNextCountdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Display rows run newest-first while canonical lists and playback navigation stay ascending. */
class EpisodeDisplayOrderTest {

    private fun aired(number: Int) =
        Episode(episodeNumber = number.toDouble(), airedOn = "2020-01-01", title = "Ep $number")

    private fun future(number: Int) =
        Episode(episodeNumber = number.toDouble(), airedOn = "2099-01-01", title = "Future $number")

    private fun progress(fraction: Float) =
        EpisodeProgress(positionMs = (fraction * 1000).toInt().toLong(), durationMs = 1000L)

    @Test
    fun anime_detail_displays_newest_first_without_reordering_canonical_episodes() {
        val ascending = DetailUiState(episodes = listOf(aired(1), aired(2), aired(3)))
        assertEquals(listOf(3, 2, 1), ascending.displayEpisodes.map { it.number })
        assertEquals(listOf(1, 2, 3), ascending.episodes.map { it.number })

        val unsorted = DetailUiState(episodes = listOf(aired(2), aired(1), aired(3)))
        assertEquals(listOf(3, 2, 1), unsorted.displayEpisodes.map { it.number })
        assertEquals(listOf(2, 1, 3), unsorted.episodes.map { it.number })

        assertEquals(
            listOf(7),
            DetailUiState(episodes = listOf(aired(7))).displayEpisodes.map {
                it.number
            }
        )
        assertTrue(DetailUiState().displayEpisodes.isEmpty())
    }

    @Test
    fun locked_and_upcoming_anime_rows_stay_visible_in_descending_display_order() {
        val state =
            DetailUiState(
                episodes =
                    listOf(
                        aired(1),
                        future(2),
                        Episode(episodeNumber = 3.0, title = "Locked no date")
                    ),
                releasedNumbers = setOf(1),
                watched = mapOf(1 to progress(0.5f))
            )

        assertEquals(listOf(3, 2, 1), state.displayEpisodes.map { it.number })
        assertEquals(3, state.displayEpisodes.size)
        assertEquals(setOf(1), state.releasedNumbers)
        assertEquals(0.5f, state.watched[1]!!.fraction)
    }

    @Test
    fun detail_next_episode_is_order_independent_and_keeps_unwatched_precedence() {
        val descending = DetailUiState(episodes = (5 downTo 1).map(::aired))

        assertEquals(1, descending.nextEpisode())
        assertEquals(
            3,
            descending
                .copy(
                    watched =
                        mapOf(
                            1 to progress(1f),
                            2 to progress(0.9f),
                            3 to progress(0.5f)
                        )
                )
                .nextEpisode()
        )
        assertEquals(
            5,
            descending
                .copy(
                    watched =
                        (1..5).associateWith { progress(1f) }
                )
                .nextEpisode()
        )
    }

    @Test
    fun detail_next_episode_falls_back_to_lowest_visible_or_one() {
        val noReleased =
            DetailUiState(
                episodes =
                    listOf(
                        future(5),
                        future(3),
                        future(2),
                        Episode(episodeNumber = 1.0) // placeholder without a real schedule
                    )
            )
        assertTrue(noReleased.releasedEpisodes.isEmpty())
        assertEquals(2, noReleased.nextEpisode())
        assertEquals(1, DetailUiState().nextEpisode())
    }

    @Test
    fun tv_detail_displays_newest_first_and_movies_have_no_episode_rows() {
        val tv =
            ShowDetailUiState(
                detail =
                    MediaDetail(
                        id = "show",
                        kind = MediaKind.TV,
                        title = "Show",
                        seasons = listOf(SeasonInfo(1, "Season 1", 3))
                    ),
                episodes =
                    listOf(
                        MediaEpisode(number = 1),
                        MediaEpisode(number = 3),
                        MediaEpisode(number = 2)
                    )
            )
        assertEquals(listOf(3, 2, 1), tv.displayEpisodes.map { it.number })
        assertEquals(listOf(1, 3, 2), tv.episodes.map { it.number })
        assertEquals(
            listOf(SeasonInfo(1, "Season 1", 3)),
            tv.detail?.seasons
        )

        val movie =
            ShowDetailUiState(
                detail =
                    MediaDetail(
                        id = "movie",
                        kind = MediaKind.MOVIE,
                        title = "Movie"
                    ),
                episodes = emptyList()
            )
        assertTrue(movie.displayEpisodes.isEmpty())
        assertTrue(ShowDetailUiState().displayEpisodes.isEmpty())
    }

    private fun episodes(numbers: List<Int>) =
        numbers.map { Episode(episodeNumber = it.toDouble(), kind = "regular") }

    @Test
    fun anime_neighbour_helpers_are_order_independent_on_descending_and_shuffled_lists() {
        val descending = episodes(listOf(5, 4, 3, 2, 1))

        assertEquals(4, nextEpisodeNumber(descending, 3))
        assertEquals(2, previousEpisodeNumber(descending, 3))
        assertEquals(2, nextEpisodeNumber(descending, 1))
        assertNull(previousEpisodeNumber(descending, 1))
        assertNull(nextEpisodeNumber(descending, 5))
        assertEquals(4, previousEpisodeNumber(descending, 5))
        assertEquals(1, nextEpisodeNumber(descending, 0))
        assertEquals(5, previousEpisodeNumber(descending, 99))

        val shuffled = episodes(listOf(4, 1, 3, 2))
        assertEquals(3, nextEpisodeNumber(shuffled, 2))
        assertEquals(1, previousEpisodeNumber(shuffled, 2))
        assertEquals(2, nextEpisodeNumber(shuffled, 1))
        assertNull(previousEpisodeNumber(shuffled, 1))

        val single = episodes(listOf(2))
        assertNull(nextEpisodeNumber(single, 2))
        assertNull(previousEpisodeNumber(single, 2))
    }

    @Test
    fun regular_episodes_still_filter_specials_before_order_independent_navigation() {
        val raw =
            listOf(
                Episode(episodeNumber = 1.0, kind = "regular"),
                Episode(episodeNumber = 2.0, kind = "regular"),
                Episode(episodeNumber = 20001.0, kind = "special"),
                Episode(episodeNumber = 20002.0, kind = "special")
            )
        val kept = regularEpisodes(raw).reversed()

        assertEquals(listOf(2, 1), kept.map { it.number })
        assertEquals(2, nextEpisodeNumber(kept, 1))
        assertEquals(1, previousEpisodeNumber(kept, 2))
        assertNull(nextEpisodeNumber(kept, 2))
    }

    @Test
    fun tv_neighbours_ignore_episode_list_order_and_still_skip_specials() {
        val seasons =
            listOf(
                SeasonInfo(0, "Specials", 2),
                SeasonInfo(1, "Season 1", 3),
                SeasonInfo(2, "Season 2", 2)
            )
        val episodesBySeason =
            mapOf(
                0 to listOf(MediaEpisode(2), MediaEpisode(1)),
                1 to listOf(MediaEpisode(3), MediaEpisode(1), MediaEpisode(2)),
                2 to listOf(MediaEpisode(2), MediaEpisode(1))
            )

        assertEquals(
            EpisodeTarget(1, 2),
            tvEpisodeNeighbor(seasons, episodesBySeason, 1, 1, EpisodeDirection.NEXT)
        )
        assertEquals(
            EpisodeTarget(1, 2),
            tvEpisodeNeighbor(seasons, episodesBySeason, 1, 3, EpisodeDirection.PREVIOUS)
        )
        assertEquals(
            EpisodeTarget(2, 1),
            tvEpisodeNeighbor(seasons, episodesBySeason, 1, 3, EpisodeDirection.NEXT)
        )
        assertEquals(
            EpisodeTarget(1, 3),
            tvEpisodeNeighbor(seasons, episodesBySeason, 2, 1, EpisodeDirection.PREVIOUS)
        )
        assertNull(tvEpisodeNeighbor(seasons, episodesBySeason, 1, 1, EpisodeDirection.PREVIOUS))
        assertNull(tvEpisodeNeighbor(seasons, episodesBySeason, 2, 2, EpisodeDirection.NEXT))
    }

    private fun option() = StreamOption(
        track = "embed",
        label = "Provider",
        stream =
            ResolvedEmbed(
                url = "https://cdn.example/a.m3u8",
                headers = emptyMap(),
                provider = "Provider"
            )
                .asStream()
    )

    private fun animeState(episodes: List<Episode>, current: Int, loading: Boolean = false) =
        PlayerUiState(
            episode = current,
            season = 0,
            kind = MediaKind.ANIME.name,
            mediaId = "anime",
            title = "Anime",
            embedPlayback = false,
            episodes = episodes,
            options = listOf(option()),
            loading = loading,
            artworkUrl = "cover"
        )

    @Test
    fun player_up_next_flags_and_countdown_work_on_descending_episode_lists() {
        val descending = episodes(listOf(5, 4, 3, 2, 1))
        val middle = animeState(descending, current = 3)

        assertTrue(middle.hasNextPlaybackEpisode())
        assertTrue(middle.hasPreviousPlaybackEpisode())
        assertEquals(5, middle.startingUpNextCountdown().upNextSeconds)

        val finale = animeState(descending, current = 5)
        assertFalse(finale.hasNextPlaybackEpisode())
        assertTrue(finale.hasPreviousPlaybackEpisode())
        assertNull(finale.startingUpNextCountdown().upNextSeconds)

        val first = animeState(descending, current = 1)
        assertTrue(first.hasNextPlaybackEpisode())
        assertFalse(first.hasPreviousPlaybackEpisode())

        assertNull(
            animeState(
                descending,
                current = 3,
                loading = true
            ).startingUpNextCountdown().upNextSeconds
        )
        assertNull(
            animeState(
                descending,
                current = 3
            ).copy(options = emptyList()).startingUpNextCountdown().upNextSeconds
        )
    }
}
