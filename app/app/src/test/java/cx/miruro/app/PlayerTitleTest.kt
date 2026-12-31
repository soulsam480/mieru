package cx.miruro.app

import cx.miruro.app.ui.player.playerDisplayTitle
import org.junit.Assert.assertEquals
import org.junit.Test

/** The player top bar shows the show name even when the entry title carries an episode suffix. */
class PlayerTitleTest {

    @Test
    fun trailing_episode_suffix_is_stripped_from_the_show_title() {
        assertEquals("Paw & Palaces", playerDisplayTitle("Paw & Palaces · EP 6"))
        assertEquals("Paw & Palaces", playerDisplayTitle("Paw & Palaces · EP 15"))
        assertEquals("Paw & Palaces", playerDisplayTitle("Paw & Palaces · ep 6"))
        assertEquals("Show", playerDisplayTitle("Show·EP 2"))
        assertEquals("Show", playerDisplayTitle("Show · EP 12 "))
    }

    @Test
    fun titles_with_other_middle_dots_are_left_alone() {
        assertEquals(
            "Frieren · Beyond Journey's End",
            playerDisplayTitle("Frieren · Beyond Journey's End")
        )
        assertEquals("Tower of God · Season 2", playerDisplayTitle("Tower of God · Season 2"))
        assertEquals("Show · EP 6 · Part 2", playerDisplayTitle("Show · EP 6 · Part 2"))
        assertEquals("Show · EP 6a", playerDisplayTitle("Show · EP 6a"))
        assertEquals("EP 6", playerDisplayTitle("EP 6"))
        assertEquals("Paw & Palaces", playerDisplayTitle("Paw & Palaces"))
        assertEquals("", playerDisplayTitle(""))
    }
}
