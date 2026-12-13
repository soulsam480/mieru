package cx.miruro.app

import cx.miruro.app.ui.player.RestoreDecision
import cx.miruro.app.ui.player.restoreDecision
import org.junit.Assert.assertEquals
import org.junit.Test

/** The per-choice restore lifecycle, without Media3 or Android. */
class RestoreDecisionTest {

    private fun decide(
        requested: Boolean = true,
        done: Boolean = false,
        stillWanted: Boolean = true,
        groupsAvailable: Boolean = true,
        found: Boolean = false
    ) = restoreDecision(requested, done, stillWanted, groupsAvailable, found)

    @Test
    fun a_found_track_applies_once() {
        assertEquals(RestoreDecision.APPLY, decide(found = true))
        assertEquals(
            "an applied track must not apply again",
            RestoreDecision.DROP,
            decide(done = true, found = true)
        )
    }

    @Test
    fun a_manual_selection_wins_over_the_restore() {
        assertEquals(RestoreDecision.DROP, decide(stillWanted = false, found = true))
    }

    @Test
    fun a_missing_track_drops_once_its_type_is_available() {
        assertEquals(
            RestoreDecision.DROP,
            decide(found = false, groupsAvailable = true)
        )
    }

    @Test
    fun a_missing_track_waits_while_its_type_is_empty() {
        assertEquals(
            RestoreDecision.WAIT,
            decide(found = false, groupsAvailable = false)
        )
    }

    @Test
    fun no_requested_track_is_a_drop() {
        assertEquals(RestoreDecision.DROP, decide(requested = false))
    }
}
