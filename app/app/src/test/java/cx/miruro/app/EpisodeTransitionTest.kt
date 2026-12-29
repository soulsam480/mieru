package cx.miruro.app

import cx.miruro.app.data.StreamOption
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.SourceSelector
import cx.miruro.app.data.embed.asStream
import cx.miruro.app.data.oneshows.EpisodeTarget
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.ui.player.PlayerUiState
import cx.miruro.app.ui.player.ProgressSnapshot
import cx.miruro.app.ui.player.ProgressTargetTracker
import cx.miruro.app.ui.player.SavedProgress
import cx.miruro.app.ui.player.advancingUpNext
import cx.miruro.app.ui.player.canTransitionEpisode
import cx.miruro.app.ui.player.claimUpNextAction
import cx.miruro.app.ui.player.forEpisode
import cx.miruro.app.ui.player.progressSaveFor
import cx.miruro.app.ui.player.progressSnapshot
import cx.miruro.app.ui.player.startingUpNextCountdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Loading/failure progress identity, transition guards and guarded up-next one-shot actions. */
class EpisodeTransitionTest {

    private fun embed(provider: String, server: String, providerId: String = "") = ResolvedEmbed(
        url = "https://cdn.example/$provider-$server.m3u8",
        headers = emptyMap(),
        provider = provider,
        server = server,
        providerId = providerId
    )

    private fun option(
        provider: String = "Main 5 · Atlas",
        server: String = "Atlas",
        providerId: String = "MAIN_5"
    ) = StreamOption(
        track = "embed",
        label = provider,
        stream = embed(provider, server, providerId).asStream()
    )

    private fun tvEpisode(
        season: Int = 2,
        episode: Int = 1,
        loading: Boolean = false,
        options: List<StreamOption> = listOf(option()),
        next: EpisodeTarget? = EpisodeTarget(season, episode + 1),
        previous: EpisodeTarget? = null,
        upNextSeconds: Int? = null
    ) = PlayerUiState(
        episode = episode,
        season = season,
        kind = MediaKind.TV.name,
        mediaId = "show",
        title = "Show",
        poster = "poster",
        caption = "S$season E$episode",
        embedPlayback = true,
        nextTarget = next,
        previousTarget = previous,
        options = options,
        selected = 0,
        loading = loading,
        upNextSeconds = upNextSeconds
    )

    @Test
    fun loading_and_failure_targets_never_replace_the_opened_progress_identity() {
        val tracker = ProgressTargetTracker()
        val opened = tvEpisode(season = 2, episode = 1)

        assertNull("nothing opened yet has no progress target", tracker.current)
        tracker.onOpened(opened)
        assertEquals(
            ProgressSnapshot("show", "Show", "poster", 2, 1, MediaKind.TV.name),
            tracker.current
        )

        val target =
            opened.forEpisode(EpisodeTarget(2, 2), "S2 E2", startMs = 0L)
                .copy(nextTarget = EpisodeTarget(2, 3))
        assertEquals(
            "loading S2 E2 must not move progress to S2 E2",
            ProgressSnapshot("show", "Show", "poster", 2, 1, MediaKind.TV.name),
            tracker.current
        )

        val failed = target.copy(loading = false, error = "No mirror returned a playlist")
        assertEquals(
            "a failed S2 E2 resolution must leave S2 E1 progress intact",
            ProgressSnapshot("show", "Show", "poster", 2, 1, MediaKind.TV.name),
            tracker.current
        )

        val openedNext = target.copy(loading = false, error = null)
        tracker.onOpened(openedNext)
        assertEquals(
            "only opening the new stream moves progress to S2 E2",
            ProgressSnapshot("show", "Show", "poster", 2, 2, MediaKind.TV.name),
            tracker.current
        )
    }

    @Test
    fun anime_load_transition_keeps_the_outgoing_episode_until_the_new_stream_opens() {
        val tracker = ProgressTargetTracker()
        val opened =
            PlayerUiState(
                episode = 3,
                season = 0,
                kind = MediaKind.ANIME.name,
                mediaId = "anime",
                title = "Anime",
                embedPlayback = false,
                options = listOf(option("Anime", "server")),
                loading = false,
                artworkUrl = "cover"
            )
        tracker.onOpened(opened)
        assertEquals(
            ProgressSnapshot("anime", "Anime", "cover", 0, 3, MediaKind.ANIME.name),
            tracker.current
        )

        val loadingNext = opened.copy(episode = 4, options = emptyList(), loading = true)
        assertEquals(3, tracker.current?.episode)

        tracker.onOpened(
            loadingNext.copy(options = listOf(option("Anime", "server")), loading = false)
        )
        assertEquals(4, tracker.current?.episode)
        assertEquals("anime", tracker.current?.mediaId)
    }

    @Test
    fun transition_guard_blocks_loading_and_streamless_states() {
        assertTrue(tvEpisode().canTransitionEpisode())
        assertFalse(tvEpisode(loading = true).canTransitionEpisode())
        assertFalse(tvEpisode(loading = false, options = emptyList()).canTransitionEpisode())
        assertFalse(
            tvEpisode(
                loading = false,
                options = emptyList(),
                next = EpisodeTarget(2, 2)
            ).copy(error = "offline").canTransitionEpisode()
        )
    }

    @Test
    fun rapid_double_next_or_auto_next_race_switches_only_once_and_preserves_selector() {
        val initial = tvEpisode(season = 2, episode = 1)
        val selector = SourceSelector.from(initial.stream!!)
        assertEquals("main5", selector.providerKey)
        assertTrue(initial.canTransitionEpisode())

        val firstTransition =
            initial
                .forEpisode(EpisodeTarget(2, 2), "S2 E2", startMs = 0L)
                .copy(nextTarget = EpisodeTarget(2, 3))
        assertFalse(
            "a second Next during the first load must be ignored",
            firstTransition.canTransitionEpisode()
        )
        assertEquals(2, firstTransition.season)
        assertEquals(2, firstTransition.episode)
        assertEquals(
            "the first activation's selector is not replaced by a blocked second one",
            "main5",
            selector.providerKey
        )

        val atEnd = initial.copy(upNextSeconds = 0)
        val claimed = atEnd.claimUpNextAction()
        assertTrue(claimed.claimed)
        assertNull(claimed.state.upNextSeconds)
        val autoTransition =
            claimed.state
                .forEpisode(EpisodeTarget(2, 2), "S2 E2", startMs = 0L)
                .copy(nextTarget = EpisodeTarget(2, 3))
        assertFalse(
            "a racing manual Next after auto-next claimed the action must be ignored",
            autoTransition.canTransitionEpisode()
        )
    }

    @Test
    fun up_next_countdown_ticks_cancel_and_claims_are_guarded_and_one_shot() {
        val base = tvEpisode(season = 2, episode = 1)
        assertNull(tvEpisode(next = null).startingUpNextCountdown().upNextSeconds)
        assertNull(tvEpisode(loading = true).startingUpNextCountdown().upNextSeconds)
        assertNull(
            tvEpisode(options = emptyList()).startingUpNextCountdown().upNextSeconds
        )

        val started = base.startingUpNextCountdown()
        assertEquals(5, started.upNextSeconds)
        val active = started.copy(upNextSeconds = 3)
        assertEquals(
            "starting again while active must not reset the countdown",
            3,
            active.startingUpNextCountdown().upNextSeconds
        )

        val ticked = started.advancingUpNext(expected = 5)
        assertEquals(4, ticked.upNextSeconds)
        assertEquals(
            "a stale tick after another tick must be ignored",
            4,
            ticked.advancingUpNext(expected = 5).upNextSeconds
        )
        val cancelled = ticked.copy(upNextSeconds = null)
        assertNull(
            "a waking tick after Cancel must not resurrect the countdown",
            cancelled.advancingUpNext(expected = 4).upNextSeconds
        )

        val zero = ticked.copy(upNextSeconds = 0)
        val firstClaim = zero.claimUpNextAction()
        assertTrue(firstClaim.claimed)
        assertNull(firstClaim.state.upNextSeconds)
        assertFalse(
            "Play now / zero tick may fire only once",
            firstClaim.state.claimUpNextAction().claimed
        )
        assertFalse(cancelled.claimUpNextAction().claimed)
    }

    @Test
    fun progress_save_accepts_unknown_duration_and_clamps_only_known_duration() {
        assertEquals(SavedProgress(42_000, 0), progressSaveFor(42_000, 0))
        assertEquals(SavedProgress(42_000, 0), progressSaveFor(42_000, -1))
        assertEquals(SavedProgress(42_000, 60_000), progressSaveFor(42_000, 60_000))
        assertEquals(SavedProgress(60_000, 60_000), progressSaveFor(75_000, 60_000))
        assertNull(progressSaveFor(0, 60_000))
        assertNull(progressSaveFor(-10, 0))
    }

    @Test
    fun progress_target_reports_only_real_episode_changes() {
        val tracker = ProgressTargetTracker()
        val first = tvEpisode(season = 1, episode = 1)
        assertTrue(tracker.onOpened(first))
        assertFalse(
            "a source reopen of the same episode is not a new open",
            tracker.onOpened(first.copy(options = listOf(option(provider = "Backup"))))
        )
        val next =
            first
                .forEpisode(EpisodeTarget(1, 2), "S1 E2", startMs = 0L)
                .copy(loading = false, options = listOf(option()))
        assertTrue("moving to the next episode is a new open", tracker.onOpened(next))
        assertFalse(tracker.onOpened(next))
    }
}
