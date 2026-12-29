package cx.miruro.app

import cx.miruro.app.data.SkipTime
import cx.miruro.app.ui.player.GestureHud
import cx.miruro.app.ui.player.GestureKind
import cx.miruro.app.ui.player.PlayerSheet
import cx.miruro.app.ui.player.SEEK_STEP_MILLIS
import cx.miruro.app.ui.player.SEEK_STEP_SECONDS
import cx.miruro.app.ui.player.brightnessForFraction
import cx.miruro.app.ui.player.brightnessFraction
import cx.miruro.app.ui.player.brightnessFractionForY
import cx.miruro.app.ui.player.brightnessFromSystemLevel
import cx.miruro.app.ui.player.formatPlaybackTime
import cx.miruro.app.ui.player.formatRemainingTime
import cx.miruro.app.ui.player.playerLoadingLabel
import cx.miruro.app.ui.player.seekBufferedFraction
import cx.miruro.app.ui.player.seekFractionForX
import cx.miruro.app.ui.player.seekPositionMs
import cx.miruro.app.ui.player.seekStepDescription
import cx.miruro.app.ui.player.seekThumbX
import cx.miruro.app.ui.player.shouldAutoHideChrome
import cx.miruro.app.ui.player.shouldShowBrightnessHud
import cx.miruro.app.ui.player.skipMarkerRanges
import cx.miruro.app.ui.player.topBarIsCompact
import cx.miruro.app.ui.player.upNextCountdownFraction
import cx.miruro.app.ui.player.upNextTargetLabel
import cx.miruro.app.ui.player.visibleGestureHud
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure helpers introduced by the video player redesign. */
class PlayerUiHelpersTest {

    @Test
    fun remaining_time_uses_a_negative_clock_and_clamps() {
        assertEquals(
            "-34:22",
            formatRemainingTime(positionMs = 1_350_000L, durationMs = 3_412_000L)
        )
        assertEquals("-1:04:09", formatRemainingTime(positionMs = 0L, durationMs = 3_849_000L))
        assertEquals("-0:00", formatRemainingTime(positionMs = 120_000L, durationMs = 120_000L))
        assertEquals("-0:00", formatRemainingTime(positionMs = 200_000L, durationMs = 120_000L))
        assertEquals("-0:00", formatRemainingTime(positionMs = 10_000L, durationMs = 0L))
        assertEquals("22:30", formatPlaybackTime(1_350_000L))
    }

    @Test
    fun seek_math_maps_pointer_and_thumb_positions_with_inset() {
        assertEquals(0f, seekFractionForX(x = 8f, width = 408f, insetPx = 8f), 0.0001f)
        assertEquals(0.5f, seekFractionForX(x = 204f, width = 408f, insetPx = 8f), 0.0001f)
        assertEquals(1f, seekFractionForX(x = 400f, width = 408f, insetPx = 8f), 0.0001f)
        assertEquals(0f, seekFractionForX(x = -20f, width = 408f, insetPx = 8f), 0.0001f)
        assertEquals(1f, seekFractionForX(x = 999f, width = 408f, insetPx = 8f), 0.0001f)

        assertEquals(8f, seekThumbX(fraction = 0f, width = 408f, insetPx = 8f), 0.0001f)
        assertEquals(204f, seekThumbX(fraction = 0.5f, width = 408f, insetPx = 8f), 0.0001f)
        assertEquals(400f, seekThumbX(fraction = 1f, width = 408f, insetPx = 8f), 0.0001f)
        assertEquals(8f, seekThumbX(fraction = -1f, width = 408f, insetPx = 8f), 0.0001f)
    }

    @Test
    fun seek_position_clamps_and_handles_unknown_duration() {
        assertEquals(300_000L, seekPositionMs(fraction = 0.5f, durationMs = 600_000L))
        assertEquals(0L, seekPositionMs(fraction = -0.2f, durationMs = 600_000L))
        assertEquals(600_000L, seekPositionMs(fraction = 1.5f, durationMs = 600_000L))
        assertEquals(0L, seekPositionMs(fraction = 0.5f, durationMs = 0L))
    }

    @Test
    fun buffered_fraction_tracks_the_known_range() {
        assertEquals(0.25f, seekBufferedFraction(30_000L, 120_000L), 0.0001f)
        assertEquals(1f, seekBufferedFraction(200_000L, 120_000L), 0.0001f)
        assertEquals(0f, seekBufferedFraction(-5_000L, 120_000L), 0.0001f)
        assertEquals(0f, seekBufferedFraction(30_000L, 0L), 0.0001f)
    }

    @Test
    fun skip_markers_clip_windows_and_drop_invalid_ones() {
        val windows =
            listOf(
                SkipTime("op", 10_000L, 40_000L),
                SkipTime("ed", 90_000L, 120_000L),
                SkipTime("early", -5_000L, 20_000L),
                SkipTime("bad", 50_000L, 50_000L),
                SkipTime("after", 110_000L, 130_000L)
            )
        val ranges = skipMarkerRanges(windows, durationMs = 100_000L)
        assertEquals(3, ranges.size)
        assertEquals(0.1f, ranges[0].startFraction, 0.0001f)
        assertEquals(0.4f, ranges[0].endFraction, 0.0001f)
        assertEquals(0.9f, ranges[1].startFraction, 0.0001f)
        assertEquals(1f, ranges[1].endFraction, 0.0001f)
        assertEquals(0f, ranges[2].startFraction, 0.0001f)
        assertEquals(0.2f, ranges[2].endFraction, 0.0001f)
        assertTrue(skipMarkerRanges(windows, durationMs = 0L).isEmpty())
    }

    @Test
    fun loading_label_matches_loading_and_buffering_state() {
        assertEquals(
            "Resolving sources…",
            playerLoadingLabel(loading = true, hasStream = false, buffering = true)
        )
        assertEquals(
            "Resolving sources…",
            playerLoadingLabel(loading = true, hasStream = false, buffering = false)
        )
        assertEquals(
            "Buffering",
            playerLoadingLabel(loading = true, hasStream = true, buffering = false)
        )
        assertEquals(
            "Buffering",
            playerLoadingLabel(loading = false, hasStream = true, buffering = true)
        )
        assertNull(playerLoadingLabel(loading = false, hasStream = true, buffering = false))
    }

    @Test
    fun up_next_fraction_and_target_label_keep_existing_copy() {
        assertEquals(0f, upNextCountdownFraction(5), 0.0001f)
        assertEquals(0.4f, upNextCountdownFraction(3), 0.0001f)
        assertEquals(1f, upNextCountdownFraction(0), 0.0001f)
        assertEquals(1f, upNextCountdownFraction(-4), 0.0001f)
        assertEquals(0f, upNextCountdownFraction(99), 0.0001f)

        assertEquals("S2 E6", upNextTargetLabel(nextLabel = "S2 E6", nextEpisode = null))
        assertEquals("EP 7", upNextTargetLabel(nextLabel = null, nextEpisode = 7))
        assertEquals("S1 E2", upNextTargetLabel(nextLabel = "S1 E2", nextEpisode = 7))
        assertNull(upNextTargetLabel(nextLabel = null, nextEpisode = null))
    }

    @Test
    fun chrome_auto_hides_only_when_playing_without_sheet_or_interaction() {
        assertTrue(
            shouldAutoHideChrome(
                visible = true,
                playing = true,
                openSheet = PlayerSheet.None,
                interactionActive = false
            )
        )
        assertFalse(
            shouldAutoHideChrome(
                visible = true,
                playing = true,
                openSheet = PlayerSheet.None,
                interactionActive = true
            )
        )
        assertFalse(
            shouldAutoHideChrome(
                visible = true,
                playing = false,
                openSheet = PlayerSheet.None,
                interactionActive = false
            )
        )
        assertFalse(
            shouldAutoHideChrome(
                visible = false,
                playing = true,
                openSheet = PlayerSheet.None,
                interactionActive = false
            )
        )
        assertFalse(
            shouldAutoHideChrome(
                visible = true,
                playing = true,
                openSheet = PlayerSheet.Sources,
                interactionActive = false
            )
        )
    }

    @Test
    fun seek_step_constants_drive_both_feedback_and_labels() {
        assertEquals(10, SEEK_STEP_SECONDS)
        assertEquals(SEEK_STEP_SECONDS * 1_000L, SEEK_STEP_MILLIS)
        assertEquals("Forward 10 seconds", seekStepDescription(SEEK_STEP_SECONDS, forward = true))
        assertEquals("Rewind 10 seconds", seekStepDescription(SEEK_STEP_SECONDS, forward = false))
        assertEquals("Forward 5 seconds", seekStepDescription(5, forward = true))
        assertEquals("Rewind 15 seconds", seekStepDescription(15, forward = false))
    }

    @Test
    fun compact_top_bar_threshold_protects_narrow_titles() {
        assertTrue(topBarIsCompact(360f))
        assertTrue(topBarIsCompact(399f))
        assertFalse(topBarIsCompact(400f))
        assertFalse(topBarIsCompact(411f))
    }

    @Test
    fun brightness_rail_maps_brightness_and_vertical_touch() {
        assertEquals(0.02f, brightnessForFraction(0f), 0.0001f)
        assertEquals(1f, brightnessForFraction(1f), 0.0001f)
        assertEquals(0.51f, brightnessForFraction(0.5f), 0.0001f)
        assertEquals(0f, brightnessFraction(0.02f), 0.0001f)
        assertEquals(1f, brightnessFraction(1f), 0.0001f)
        assertEquals(0.5f, brightnessFraction(brightnessForFraction(0.5f)), 0.0001f)
        assertEquals(0f, brightnessFraction(-1f), 0.0001f)
        assertEquals(1f, brightnessFraction(3f), 0.0001f)

        assertEquals(1f, brightnessFractionForY(y = 4f, height = 100f, insetPx = 4f), 0.0001f)
        assertEquals(0f, brightnessFractionForY(y = 96f, height = 100f, insetPx = 4f), 0.0001f)
        assertEquals(0.5f, brightnessFractionForY(y = 50f, height = 100f, insetPx = 4f), 0.0001f)
        assertEquals(1f, brightnessFractionForY(y = 0f, height = 100f, insetPx = 4f), 0.0001f)
        assertEquals(0f, brightnessFractionForY(y = 200f, height = 100f, insetPx = 4f), 0.0001f)
    }

    @Test
    fun system_brightness_level_normalizes_to_the_rail_range() {
        assertEquals(0.02f, brightnessFromSystemLevel(0), 0.0001f)
        assertEquals(1f, brightnessFromSystemLevel(255), 0.0001f)
        assertEquals(1f, brightnessFromSystemLevel(999), 0.0001f)
        assertEquals(0.5f, brightnessFromSystemLevel(128), 0.01f)
    }

    @Test
    fun brightness_gesture_hud_only_appears_without_chrome() {
        assertFalse(shouldShowBrightnessHud(chromeVisible = true))
        assertTrue(shouldShowBrightnessHud(chromeVisible = false))

        val brightnessHud = GestureHud(GestureKind.Brightness, 0.6f)
        assertNull(visibleGestureHud(brightnessHud, chromeVisible = true))
        assertEquals(brightnessHud, visibleGestureHud(brightnessHud, chromeVisible = false))
        assertNull(visibleGestureHud(null, chromeVisible = false))

        val volumeHud = GestureHud(GestureKind.Volume, 0.4f)
        assertEquals(volumeHud, visibleGestureHud(volumeHud, chromeVisible = true))
        assertEquals(volumeHud, visibleGestureHud(volumeHud, chromeVisible = false))
    }
}
