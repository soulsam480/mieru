package cx.miruro.app

import cx.miruro.app.data.StreamOption
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.SourceSelector
import cx.miruro.app.data.embed.asStream
import cx.miruro.app.ui.player.PlayerUiState
import cx.miruro.app.ui.player.SOURCE_SWITCH_NOTICE
import cx.miruro.app.ui.player.SourcePreferenceState
import cx.miruro.app.ui.player.sourceSwitchPlan
import cx.miruro.app.ui.player.withAutoSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Preferred-source auto-promotion decisions: one switch, manual override cancels, no-op cases. */
class SourcePromotionTest {

    private fun option(
        provider: String,
        server: String,
        quality: String = "",
        providerId: String = "",
        url: String = "https://cdn.example/$provider-$server-$quality.m3u8"
    ) = StreamOption(
        track = "embed",
        label = provider,
        stream =
            ResolvedEmbed(
                url = url,
                headers = emptyMap(),
                provider = provider,
                server = server,
                providerId = providerId,
                quality = quality
            )
                .asStream()
    )

    private fun selector(provider: String, server: String, quality: String = "") =
        SourceSelector.from(
            ResolvedEmbed(
                url = "https://cdn.example/old.m3u8",
                headers = emptyMap(),
                provider = provider,
                server = server,
                quality = quality
            )
        )

    private val fallback =
        option("Main 2 · Nova", "Nova", url = "https://cdn.example/fallback.m3u8")
    private val preferred =
        option(
            "Main 5 · Atlas",
            "Atlas",
            providerId = "MAIN_5",
            url = "https://cdn.example/preferred.m3u8"
        )

    @Test
    fun preferred_arriving_after_fallback_switches_once_using_the_source_switch_path() {
        val preference = SourcePreferenceState(selector("Main 5 · Atlas", "Atlas"))

        assertNull("fallback alone must not switch", preference.decide(listOf(fallback), 0))
        assertTrue("the preferred source is still expected", preference.hasPending)

        val options = listOf(fallback, preferred)
        assertEquals(1, preference.decide(options, selected = 0))
        assertFalse("the preference is consumed after one switch", preference.hasPending)
        assertNull("a later snapshot must not switch again", preference.decide(options, 0))

        val plan =
            sourceSwitchPlan(
                newEpisode = false,
                openedSource = fallback.sourceId,
                newSource = preferred.sourceId
            )
        assertTrue("switching sources restores tracks", plan.restoreTracks)
        assertTrue("switching sources resets the old quality label", plan.resetQuality)
    }

    @Test
    fun manual_selection_cancels_a_pending_preference() {
        val preference = SourcePreferenceState(selector("Main 5 · Atlas", "Atlas"))
        assertTrue(preference.hasPending)

        preference.onManualSelection()
        assertFalse(preference.hasPending)
        assertNull(preference.decide(listOf(fallback, preferred), selected = 0))
        assertNull(preference.decide(listOf(fallback, preferred), selected = 0))
    }

    @Test
    fun preferred_unavailable_never_switches() {
        val preference = SourcePreferenceState(selector("Main 5 · Atlas", "Atlas"))
        val other = option("Main 6 · Dcloud", "dcloud")

        assertNull(preference.decide(listOf(fallback, other), 0))
        assertNull(preference.decide(listOf(fallback, other), 1))
        assertTrue("no match keeps waiting for the provider to arrive", preference.hasPending)
    }

    @Test
    fun already_selected_preferred_source_does_not_switch_and_consumes_preference() {
        val preference = SourcePreferenceState(selector("Main 5 · Atlas", "Atlas"))

        assertNull(preference.decide(listOf(preferred, fallback), selected = 0))
        assertFalse(preference.hasPending)
        assertNull(preference.decide(listOf(preferred, fallback), selected = 1))
    }

    @Test
    fun cached_unhealthy_preferred_source_is_never_auto_selected() {
        val preference = SourcePreferenceState(selector("Main 5 · Atlas", "Atlas"))
        val deadPreferred =
            option(
                "Main 5 · Atlas",
                "Atlas",
                providerId = "MAIN_5",
                url = "https://cdn.example/dead.m3u8"
            )
        val healthyIds = setOf(fallback.sourceId)

        assertNull(preference.decide(listOf(fallback, deadPreferred), 0, healthyIds))
        assertTrue("the preferred source is still expected from the session", preference.hasPending)

        val livePreferred =
            option(
                "Main 5 · Atlas",
                "Atlas",
                providerId = "MAIN_5",
                url = "https://cdn.example/live.m3u8"
            )
        assertEquals(
            2,
            preference.decide(
                listOf(fallback, deadPreferred, livePreferred),
                0,
                healthyIds + livePreferred.sourceId
            )
        )
    }

    @Test
    fun quality_tie_break_picks_the_matching_quality_when_promoting() {
        val preference =
            SourcePreferenceState(selector("Main 1 · Miami", "Miami", quality = "720p"))
        val hd = option("Main 1 · Miami", "Miami", quality = "1080p")
        val sd = option("Main 1 · Miami", "Miami", quality = "720p")

        assertEquals(2, preference.decide(listOf(fallback, hd, sd), selected = 0))
    }

    @Test
    fun auto_selection_keeps_the_position_and_sets_the_notice() {
        val state =
            PlayerUiState(
                episode = 2,
                season = 1,
                kind = "TV",
                mediaId = "show",
                title = "Show",
                embedPlayback = true,
                options = listOf(fallback, preferred),
                selected = 0,
                startPositionMs = 12_345L,
                autoSelect = 1,
                loading = false
            )

        val withoutPosition = state.withAutoSelection(1, positionMs = null)
        assertEquals(listOf(preferred, fallback), withoutPosition.options)
        assertEquals(0, withoutPosition.selected)
        assertEquals(12_345L, withoutPosition.startPositionMs)
        assertNull(withoutPosition.autoSelect)
        assertEquals(SOURCE_SWITCH_NOTICE, withoutPosition.sourceNotice)

        val withPosition = state.withAutoSelection(1, positionMs = 67_890L)
        assertEquals(0, withPosition.selected)
        assertEquals(67_890L, withPosition.startPositionMs)
        assertEquals(SOURCE_SWITCH_NOTICE, withPosition.sourceNotice)
    }

    @Test
    fun auto_selection_of_an_invalid_index_is_a_no_op() {
        val state =
            PlayerUiState(
                embedPlayback = true,
                options = listOf(fallback, preferred),
                selected = 0
            )
        assertEquals(state, state.withAutoSelection(9, positionMs = 500L))
    }
}
