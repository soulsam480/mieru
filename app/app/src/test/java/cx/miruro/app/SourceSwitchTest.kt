package cx.miruro.app

import cx.miruro.app.ui.player.sourceSwitchPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only an in-episode source switch restores tracks and clears the old quality label. */
class SourceSwitchTest {

    @Test
    fun appending_a_sibling_source_changes_nothing() {
        val plan = sourceSwitchPlan(newEpisode = false, openedSource = "a", newSource = "a")

        assertFalse(plan.restoreTracks)
        assertFalse(plan.resetQuality)
    }

    @Test
    fun selecting_another_source_restores_tracks_and_clears_quality() {
        val plan = sourceSwitchPlan(newEpisode = false, openedSource = "a", newSource = "b")

        assertTrue(plan.restoreTracks)
        assertTrue(plan.resetQuality)
    }

    @Test
    fun first_open_and_new_episode_do_not_use_source_switch_restore() {
        val first = sourceSwitchPlan(newEpisode = false, openedSource = null, newSource = "a")
        assertEquals(false, first.restoreTracks)
        assertEquals(false, first.resetQuality)

        val nextEpisode = sourceSwitchPlan(newEpisode = true, openedSource = "a", newSource = "b")
        assertFalse(nextEpisode.restoreTracks)
        assertFalse(nextEpisode.resetQuality)
    }
}
