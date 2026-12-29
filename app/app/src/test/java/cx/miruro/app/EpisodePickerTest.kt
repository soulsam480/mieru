package cx.miruro.app

import cx.miruro.app.data.Episode
import cx.miruro.app.data.EpisodeProgress
import cx.miruro.app.data.ResolvedStream
import cx.miruro.app.data.StreamOption
import cx.miruro.app.data.oneshows.EpisodeTarget
import cx.miruro.app.data.oneshows.MediaEpisode
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.SeasonInfo
import cx.miruro.app.ui.player.EpisodePickerMode
import cx.miruro.app.ui.player.EpisodePickerState
import cx.miruro.app.ui.player.EpisodeSelectionOutcome
import cx.miruro.app.ui.player.PlayerUiState
import cx.miruro.app.ui.player.UpNextPickerGate
import cx.miruro.app.ui.player.advancingUpNext
import cx.miruro.app.ui.player.animeEpisodeSelectable
import cx.miruro.app.ui.player.animePickerItems
import cx.miruro.app.ui.player.canStartUpNextCountdown
import cx.miruro.app.ui.player.cancellingUpNextCountdown
import cx.miruro.app.ui.player.claimUpNextAction
import cx.miruro.app.ui.player.defaultPickerSeason
import cx.miruro.app.ui.player.episodePickerMode
import cx.miruro.app.ui.player.episodeSelectionOutcome
import cx.miruro.app.ui.player.episodeStartPositionMs
import cx.miruro.app.ui.player.normalizePickerSeason
import cx.miruro.app.ui.player.selectingSeason
import cx.miruro.app.ui.player.showsEpisodePicker
import cx.miruro.app.ui.player.startingUpNextCountdown
import cx.miruro.app.ui.player.tvEpisodeExists
import cx.miruro.app.ui.player.tvPickerItems
import cx.miruro.app.ui.player.tvPickerState
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodePickerTest {

    private fun aired(number: Int, title: String = "Ep $number") =
        Episode(episodeNumber = number.toDouble(), airedOn = "2020-01-01", title = title)

    private fun upcoming(number: Int, date: String = "2099-01-01") = Episode(
        episodeNumber = number.toDouble(),
        airedOn = date,
        title = "Future $number",
        durationSeconds = 1500
    )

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

    private fun playerState(
        kind: MediaKind,
        season: Int = 0,
        episode: Int = 1,
        loading: Boolean = false,
        options: List<StreamOption> = listOf(option()),
        episodes: List<Episode> = emptyList()
    ) = PlayerUiState(
        episode = episode,
        season = season,
        kind = kind.name,
        mediaId = "media",
        title = "Title",
        embedPlayback = kind == MediaKind.TV,
        episodes = episodes,
        options = options,
        loading = loading
    )

    @Test
    fun tv_picker_items_sort_newest_first_and_attach_progress_and_current_marker() {
        val episodes =
            listOf(
                MediaEpisode(
                    number = 1,
                    title = "",
                    airDate = "2020-01-01",
                    runtimeMinutes = 24
                ),
                MediaEpisode(
                    number = 3,
                    title = "Finale",
                    stillUrl = "still-3",
                    airDate = "2020-01-15",
                    runtimeMinutes = 30
                ),
                MediaEpisode(number = 2, title = "Middle", airDate = "2020-01-08")
            )
        val items =
            tvPickerItems(
                episodes = episodes,
                selectedSeason = 1,
                currentSeason = 1,
                currentEpisode = 2,
                watched =
                    mapOf(
                        1 to EpisodeProgress(positionMs = 500, durationMs = 1000),
                        2 to EpisodeProgress(positionMs = 0, durationMs = 1000),
                        3 to EpisodeProgress(positionMs = 950, durationMs = 1000)
                    )
            )

        assertEquals(listOf(3, 2, 1), items.map { it.number })
        assertEquals("Finale", items[0].title)
        assertEquals("still-3", items[0].thumbnailUrl)
        assertEquals("2020-01-15 · 30 min", items[0].supporting)
        assertFalse(items[0].current)
        assertEquals(0.95f, items[0].progressFraction!!, 0.001f)
        assertTrue(items[1].current)
        assertNull("zero progress hides the bar", items[1].progressFraction)
        assertEquals("Episode 1", items[2].title)
        assertEquals("2020-01-01 · 24 min", items[2].supporting)
        assertEquals(0.5f, items[2].progressFraction!!, 0.001f)

        val otherSeason =
            tvPickerItems(
                episodes = episodes,
                selectedSeason = 2,
                currentSeason = 1,
                currentEpisode = 2,
                watched = emptyMap()
            )
        assertTrue(otherSeason.none { it.current })
    }

    @Test
    fun tv_seasons_keep_existing_order_include_specials_and_default_to_current_season() {
        val seasons =
            listOf(
                SeasonInfo(0, "Specials", 2),
                SeasonInfo(2, "Season 2", 5),
                SeasonInfo(1, "Season 1", 4)
            )

        assertEquals(2, defaultPickerSeason(seasons, currentSeason = 2))
        assertEquals(1, defaultPickerSeason(seasons, currentSeason = 1))
        assertEquals(0, defaultPickerSeason(seasons, currentSeason = 7))
        assertEquals(4, defaultPickerSeason(emptyList(), currentSeason = 4))
        assertEquals(2, normalizePickerSeason(3, seasons, currentSeason = 2))
        assertEquals(0, normalizePickerSeason(0, seasons, currentSeason = 2))
        assertEquals(5, normalizePickerSeason(5, emptyList(), currentSeason = 2))

        val state =
            tvPickerState(
                seasons = seasons,
                selectedSeason = 2,
                currentSeason = 2,
                currentEpisode = 1
            )
        assertEquals(seasons, state.seasons)
        assertTrue(state.seasons.any { it.number == 0 })
    }

    @Test
    fun tv_season_switching_has_pure_loading_cached_and_error_states() {
        val initial =
            EpisodePickerState.Tv(
                seasons =
                    listOf(
                        SeasonInfo(1, "Season 1", 2),
                        SeasonInfo(2, "Season 2", 2)
                    ),
                selectedSeason = 1,
                items =
                    tvPickerItems(
                        episodes = listOf(MediaEpisode(1), MediaEpisode(2)),
                        selectedSeason = 1,
                        currentSeason = 1,
                        currentEpisode = 1,
                        watched = emptyMap()
                    ),
                episodesError = "old"
            )
        val cached =
            initial.selectingSeason(
                season = 2,
                cachedEpisodes = listOf(MediaEpisode(2), MediaEpisode(1)),
                watched = mapOf(2 to EpisodeProgress(positionMs = 250, durationMs = 1000)),
                currentSeason = 1,
                currentEpisode = 1
            )
        assertEquals(2, cached.selectedSeason)
        assertEquals(listOf(2, 1), cached.items.map { it.number })
        assertFalse(cached.episodesLoading)
        assertNull(cached.episodesError)
        assertEquals(0.25f, cached.items.first().progressFraction!!, 0.001f)
        assertFalse(cached.items.first().current)

        val loading =
            initial.selectingSeason(
                season = 3,
                cachedEpisodes = null,
                watched = emptyMap(),
                currentSeason = 1,
                currentEpisode = 1
            )
        assertEquals(3, loading.selectedSeason)
        assertTrue(loading.episodesLoading)
        assertTrue(loading.items.isEmpty())
        assertNull(loading.episodesError)

        val failed = loading.copy(episodesLoading = false, episodesError = "offline")
        assertFalse(failed.episodesLoading)
        assertEquals("offline", failed.episodesError)

        val emptyLoaded = loading.copy(episodesLoading = false, items = emptyList())
        assertTrue(emptyLoaded.items.isEmpty())

        val loadingState =
            tvPickerState(
                seasons = emptyList(),
                selectedSeason = 1,
                episodes = null,
                currentSeason = 1,
                currentEpisode = 1,
                seasonsLoading = true,
                episodesLoading = true
            )
        assertTrue(loadingState.seasonsLoading)
        assertTrue(loadingState.episodesLoading)
        val failedState =
            tvPickerState(
                seasons = emptyList(),
                selectedSeason = 1,
                episodes = emptyList(),
                currentSeason = 1,
                currentEpisode = 1,
                seasonsError = "no metadata",
                episodesError = "no episodes"
            )
        assertEquals("no metadata", failedState.seasonsError)
        assertEquals("no episodes", failedState.episodesError)
        assertTrue(failedState.items.isEmpty())
    }

    @Test
    fun anime_picker_hides_placeholders_locks_unreleased_and_orders_newest_first() {
        val today = LocalDate.of(2026, 11, 16)
        val episodes =
            listOf(
                aired(1),
                upcoming(2, "2026-11-20"),
                Episode(
                    episodeNumber = 3.0,
                    title = "Episode 57",
                    durationSeconds = 1440
                ),
                Episode(episodeNumber = 4.0, durationSeconds = 1440)
            )
        val items =
            animePickerItems(
                episodes = episodes,
                currentEpisode = 1,
                watched = mapOf(1 to EpisodeProgress(positionMs = 500, durationMs = 1000)),
                today = today
            )

        assertEquals(listOf(2, 1), items.map { it.number })
        assertFalse(items[0].released)
        assertEquals("airs 2026-11-20", items[0].supporting)
        assertFalse(items[0].current)
        assertTrue(items[1].released)
        assertTrue(items[1].current)
        assertEquals("Ep 1", items[1].title)
        assertEquals(0.5f, items[1].progressFraction!!, 0.001f)

        val fallback =
            animePickerItems(
                episodes =
                    listOf(
                        Episode(
                            episodeNumber = 5.0,
                            airedOn = "2026-10-01",
                            thumbnailUrl = "thumb-5",
                            durationSeconds = 1440
                        )
                    ),
                currentEpisode = 5,
                watched = emptyMap(),
                today = today
            )
        assertEquals("Episode 5", fallback.single().title)
        assertEquals("2026-10-01 · 24 min", fallback.single().supporting)
        assertEquals("thumb-5", fallback.single().thumbnailUrl)

        assertTrue(
            "padded placeholder rows are hidden",
            animePickerItems(
                episodes =
                    listOf(
                        Episode(
                            episodeNumber = 9.0,
                            title = "Episode 57",
                            durationSeconds = 1440
                        )
                    ),
                currentEpisode = 9,
                watched = emptyMap(),
                today = today
            )
                .isEmpty()
        )
        assertTrue(animePickerItems(emptyList(), 1, emptyMap(), today).isEmpty())
    }

    @Test
    fun anime_selection_requires_a_visible_released_episode() {
        val today = LocalDate.of(2026, 11, 16)
        val episodes =
            listOf(
                aired(1),
                upcoming(2, "2026-11-20"),
                Episode(episodeNumber = 3.0, title = "Episode 57", durationSeconds = 1440)
            )

        assertTrue(animeEpisodeSelectable(episodes, 1, today))
        assertFalse(animeEpisodeSelectable(episodes, 2, today))
        assertFalse(animeEpisodeSelectable(episodes, 3, today))
        assertFalse(animeEpisodeSelectable(episodes, 99, today))
    }

    @Test
    fun movies_hide_the_picker_while_tv_and_anime_expose_it() {
        val movie = playerState(MediaKind.MOVIE, season = 0, episode = 1)
        assertNull(movie.episodePickerMode())
        assertFalse(movie.showsEpisodePicker())

        val tv = playerState(MediaKind.TV, season = 1, episode = 1)
        assertEquals(EpisodePickerMode.TV, tv.episodePickerMode())
        assertTrue(tv.showsEpisodePicker())

        val anime = playerState(MediaKind.ANIME, episode = 1)
        assertEquals(EpisodePickerMode.ANIME, anime.episodePickerMode())
        assertTrue(anime.showsEpisodePicker())
    }

    @Test
    fun episode_start_position_restarts_finished_episodes_and_resumes_unfinished_ones() {
        assertEquals(0L, episodeStartPositionMs(null))
        assertEquals(
            "95% is finished, like ProgressStore and detail replay",
            0L,
            episodeStartPositionMs(EpisodeProgress(positionMs = 9500, durationMs = 10000))
        )
        assertEquals(
            0L,
            episodeStartPositionMs(EpisodeProgress(positionMs = 10000, durationMs = 10000))
        )
        assertEquals(
            9499L,
            episodeStartPositionMs(EpisodeProgress(positionMs = 9499, durationMs = 10000))
        )
        assertEquals(
            3000L,
            episodeStartPositionMs(EpisodeProgress(positionMs = 3000, durationMs = 10000))
        )
        assertEquals(
            "unknown duration still resumes",
            8000L,
            episodeStartPositionMs(EpisodeProgress(positionMs = 8000, durationMs = 0))
        )
        assertEquals(
            0L,
            episodeStartPositionMs(EpisodeProgress(positionMs = 0, durationMs = 10000))
        )
        assertEquals(0L, episodeStartPositionMs(EpisodeProgress(positionMs = -5, durationMs = 0)))
    }

    @Test
    fun selection_guard_blocks_loading_streamless_unknown_and_movie_targets() {
        val ready = playerState(MediaKind.TV, season = 1, episode = 1)
        assertEquals(
            EpisodeSelectionOutcome.IGNORED,
            episodeSelectionOutcome(ready.copy(loading = true), 1, 2, exists = true)
        )
        assertEquals(
            EpisodeSelectionOutcome.IGNORED,
            episodeSelectionOutcome(ready.copy(options = emptyList()), 1, 2, exists = true)
        )
        assertEquals(
            EpisodeSelectionOutcome.IGNORED,
            episodeSelectionOutcome(ready, 1, 2, exists = false)
        )
        assertEquals(
            EpisodeSelectionOutcome.IGNORED,
            episodeSelectionOutcome(
                playerState(MediaKind.MOVIE, season = 0, episode = 1),
                0,
                2,
                exists = true
            )
        )
        assertEquals(
            EpisodeSelectionOutcome.SWITCH,
            episodeSelectionOutcome(ready, 1, 2, exists = true)
        )

        val anime = playerState(MediaKind.ANIME, episode = 1, episodes = listOf(aired(1), aired(2)))
        assertEquals(
            EpisodeSelectionOutcome.SWITCH,
            episodeSelectionOutcome(
                anime,
                0,
                2,
                animeEpisodeSelectable(anime.episodes, 2)
            )
        )
        assertEquals(
            EpisodeSelectionOutcome.IGNORED,
            episodeSelectionOutcome(
                anime,
                0,
                3,
                animeEpisodeSelectable(anime.episodes, 3)
            )
        )
        assertTrue(
            tvEpisodeExists(mapOf(1 to listOf(MediaEpisode(1), MediaEpisode(2))), 1, 2)
        )
        assertFalse(tvEpisodeExists(mapOf(1 to listOf(MediaEpisode(1))), 1, 2))
        assertFalse(tvEpisodeExists(mapOf(1 to listOf(MediaEpisode(1))), 2, 1))
    }

    @Test
    fun selecting_the_current_episode_is_a_no_op() {
        val tv = playerState(MediaKind.TV, season = 2, episode = 3)
        assertEquals(
            EpisodeSelectionOutcome.CURRENT,
            episodeSelectionOutcome(tv, 2, 3, exists = true)
        )

        val anime = playerState(MediaKind.ANIME, episode = 3)
        assertEquals(
            EpisodeSelectionOutcome.CURRENT,
            episodeSelectionOutcome(anime, 0, 3, exists = true)
        )
    }

    @Test
    fun opening_the_picker_cancels_up_next_so_auto_next_cannot_claim() {
        val ready = playerState(MediaKind.TV, season = 1, episode = 1).copy(upNextSeconds = 5)
        val cancelled = ready.cancellingUpNextCountdown()

        assertEquals(5, ready.upNextSeconds)
        assertNull(cancelled.upNextSeconds)
        assertFalse(cancelled.claimUpNextAction().claimed)
        assertNull(cancelled.advancingUpNext(expected = 5).upNextSeconds)
        assertEquals(cancelled, cancelled.cancellingUpNextCountdown())
    }

    @Test
    fun countdown_start_is_blocked_and_deferred_while_picker_is_open() {
        val ended =
            playerState(MediaKind.TV, season = 1, episode = 1)
                .copy(nextTarget = EpisodeTarget(1, 2))
        assertTrue(ended.canStartUpNextCountdown())
        assertNull(ended.startingUpNextCountdown(pickerOpen = true).upNextSeconds)
        val blockedClaim = ended.copy(upNextSeconds = 3).claimUpNextAction(pickerOpen = true)
        assertFalse(blockedClaim.claimed)
        assertEquals(3, blockedClaim.state.upNextSeconds)

        val gate = UpNextPickerGate()
        gate.onEpisodesOpened(hasActiveCountdown = false)
        assertTrue(gate.isOpen)
        assertTrue(gate.deferIfOpen(ended))
        assertTrue(gate.countdownDeferred)
        assertTrue("closing resumes the deferred ended-episode countdown", gate.onEpisodesClosed())
        assertFalse(gate.isOpen)
        assertFalse(gate.countdownDeferred)
        assertEquals(
            5,
            ended.startingUpNextCountdown(pickerOpen = gate.isOpen).upNextSeconds
        )
    }

    @Test
    fun active_countdown_is_deferred_on_open_and_selection_clears_resume() {
        val counting =
            playerState(MediaKind.TV, season = 1, episode = 1)
                .copy(nextTarget = EpisodeTarget(1, 2), upNextSeconds = 3)
        val gate = UpNextPickerGate()
        gate.onEpisodesOpened(hasActiveCountdown = counting.upNextSeconds != null)
        assertTrue(gate.countdownDeferred)
        val cancelled = counting.cancellingUpNextCountdown()
        assertNull(cancelled.upNextSeconds)
        assertNull(cancelled.advancingUpNext(expected = 3).upNextSeconds)

        gate.onEpisodeSelected()
        assertFalse("selection leaves the countdown cancelled", gate.onEpisodesClosed())
        assertFalse(gate.isOpen)
        assertFalse(gate.countdownDeferred)
        assertNull(
            cancelled.copy(
                loading = true,
                options = emptyList()
            ).startingUpNextCountdown().upNextSeconds
        )
    }

    @Test
    fun closing_picker_without_an_ended_signal_does_not_start_a_countdown() {
        val gate = UpNextPickerGate()
        gate.onEpisodesOpened(hasActiveCountdown = false)
        assertFalse(gate.onEpisodesClosed())
        assertFalse(gate.isOpen)
        assertFalse(gate.onEpisodesClosed())
    }
}
