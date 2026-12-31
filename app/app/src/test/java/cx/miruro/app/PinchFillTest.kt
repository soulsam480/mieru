package cx.miruro.app

import cx.miruro.app.ui.player.PINCH_FILL_ZOOM
import cx.miruro.app.ui.player.PINCH_FIT_ZOOM
import cx.miruro.app.ui.player.pinchFillTarget
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pinch thresholds with a dead zone so a mild pinch leaves the fill state alone. */
class PinchFillTest {

    @Test
    fun spreading_fingers_fills_only_once_past_the_outer_threshold() {
        assertTrue(pinchFillTarget(PINCH_FILL_ZOOM, current = false))
        assertTrue(pinchFillTarget(1.4f, current = false))
        assertFalse(pinchFillTarget(PINCH_FILL_ZOOM - 0.01f, current = false))
        assertFalse(pinchFillTarget(1.05f, current = false))
        assertFalse(pinchFillTarget(1f, current = false))
    }

    @Test
    fun pinching_in_fits_only_once_past_the_inner_threshold() {
        assertFalse(pinchFillTarget(PINCH_FIT_ZOOM, current = true))
        assertFalse(pinchFillTarget(0.6f, current = true))
        assertTrue(pinchFillTarget(PINCH_FIT_ZOOM + 0.01f, current = true))
        assertTrue(pinchFillTarget(0.95f, current = true))
        assertTrue(pinchFillTarget(1f, current = true))
    }

    @Test
    fun mild_pinch_in_the_dead_zone_keeps_the_current_state() {
        assertTrue(pinchFillTarget(1.1f, current = true))
        assertFalse(pinchFillTarget(0.9f, current = false))
        assertTrue(pinchFillTarget(PINCH_FILL_ZOOM - 0.01f, current = true))
        assertFalse(pinchFillTarget(PINCH_FIT_ZOOM + 0.01f, current = false))
    }
}
