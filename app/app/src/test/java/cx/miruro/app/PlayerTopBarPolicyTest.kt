package cx.miruro.app

import cx.miruro.app.ui.player.episodeNavSlots
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TV keeps stable top-bar episode slots; anime and movies keep their existing controls. */
class PlayerTopBarPolicyTest {

    @Test
    fun tv_loading_keeps_both_slots_present_but_disabled() {
        val initial = episodeNavSlots(
            isTvEmbed = true,
            loading = true,
            hasPreviousTarget = false,
            hasNextTarget = false
        )
        assertTrue(initial.showPrevious)
        assertTrue(initial.showNext)
        assertFalse(initial.previousEnabled)
        assertFalse(initial.nextEnabled)

        val switching = episodeNavSlots(
            isTvEmbed = true,
            loading = true,
            hasPreviousTarget = true,
            hasNextTarget = true
        )
        assertTrue("Prev slot stays reserved during loading", switching.showPrevious)
        assertTrue("Next slot stays reserved during loading", switching.showNext)
        assertFalse("Prev is disabled while loading", switching.previousEnabled)
        assertFalse("Next is disabled while loading", switching.nextEnabled)
    }

    @Test
    fun tv_slots_update_to_the_new_episode_neighbours_after_loading() {
        val first = episodeNavSlots(
            isTvEmbed = true,
            loading = false,
            hasPreviousTarget = false,
            hasNextTarget = true
        )
        assertTrue(first.showPrevious)
        assertFalse(first.previousEnabled)
        assertTrue(first.showNext)
        assertTrue(first.nextEnabled)

        val finale = episodeNavSlots(
            isTvEmbed = true,
            loading = false,
            hasPreviousTarget = true,
            hasNextTarget = false
        )
        assertTrue(finale.previousEnabled)
        assertTrue(finale.showNext)
        assertFalse(finale.nextEnabled)

        val middle = episodeNavSlots(
            isTvEmbed = true,
            loading = false,
            hasPreviousTarget = true,
            hasNextTarget = true
        )
        assertTrue(middle.previousEnabled)
        assertTrue(middle.nextEnabled)
    }

    @Test
    fun tv_no_neighbor_at_rest_keeps_disabled_placeholders_not_interactive_controls() {
        val slots = episodeNavSlots(
            isTvEmbed = true,
            loading = false,
            hasPreviousTarget = false,
            hasNextTarget = false
        )
        assertTrue(slots.showPrevious)
        assertTrue(slots.showNext)
        assertFalse(slots.previousEnabled)
        assertFalse(slots.nextEnabled)
    }

    @Test
    fun tv_slot_positions_are_stable_across_loading_and_rest_states() {
        val states = listOf(
            episodeNavSlots(true, loading = true, hasPreviousTarget = false, hasNextTarget = false),
            episodeNavSlots(true, loading = true, hasPreviousTarget = true, hasNextTarget = true),
            episodeNavSlots(true, loading = false, hasPreviousTarget = false, hasNextTarget = true),
            episodeNavSlots(true, loading = false, hasPreviousTarget = true, hasNextTarget = false),
            episodeNavSlots(true, loading = false, hasPreviousTarget = true, hasNextTarget = true)
        )
        states.forEach { slots ->
            assertTrue(slots.showPrevious)
            assertTrue(slots.showNext)
        }
    }

    @Test
    fun movies_keep_no_tv_episode_controls() {
        val slots = episodeNavSlots(
            isTvEmbed = false,
            loading = false,
            hasPreviousTarget = false,
            hasNextTarget = false
        )
        assertFalse(slots.showPrevious)
        assertFalse(slots.showNext)
        assertFalse(slots.previousEnabled)
        assertFalse(slots.nextEnabled)
    }

    @Test
    fun anime_controls_remain_hidden_when_unavailable_and_enabled_when_present() {
        val none = episodeNavSlots(false, loading = false, false, false)
        assertFalse(none.showPrevious)
        assertFalse(none.showNext)

        val middle = episodeNavSlots(false, loading = false, true, true)
        assertTrue(middle.showPrevious)
        assertTrue(middle.previousEnabled)
        assertTrue(middle.showNext)
        assertTrue(middle.nextEnabled)

        val onlyNext = episodeNavSlots(false, loading = true, false, true)
        assertFalse(onlyNext.showPrevious)
        assertTrue(onlyNext.showNext)
        assertTrue(onlyNext.nextEnabled)
    }
}
