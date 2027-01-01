package cx.miruro.app

import cx.miruro.app.ui.NavMotion
import cx.miruro.app.ui.ROUTE_ANIME
import cx.miruro.app.ui.ROUTE_EMBED_PLAYER
import cx.miruro.app.ui.ROUTE_PLAYER
import cx.miruro.app.ui.ROUTE_SHOWS_MOVIE
import cx.miruro.app.ui.ROUTE_SHOWS_TV
import cx.miruro.app.ui.navMotion
import org.junit.Assert.assertEquals
import org.junit.Test

class NavTransitionsTest {

    @Test
    fun section_tab_changes_crossfade() {
        val sections = listOf(ROUTE_ANIME, ROUTE_SHOWS_TV, ROUTE_SHOWS_MOVIE)
        for (from in sections) {
            for (to in sections) {
                assertEquals("$from -> $to", NavMotion.SECTION_FADE, navMotion(from, to))
            }
        }
    }

    @Test
    fun player_changes_fade_quickly_from_any_screen() {
        assertEquals(NavMotion.PLAYER_FADE, navMotion("detail/1", ROUTE_PLAYER))
        assertEquals(NavMotion.PLAYER_FADE, navMotion(ROUTE_PLAYER, "detail/1"))
        assertEquals(NavMotion.PLAYER_FADE, navMotion("shows/{kind}/{id}", ROUTE_EMBED_PLAYER))
        assertEquals(NavMotion.PLAYER_FADE, navMotion(ROUTE_EMBED_PLAYER, ROUTE_SHOWS_TV))
    }

    @Test
    fun pushed_pages_slide_between_sections_search_and_detail() {
        assertEquals(NavMotion.PUSH, navMotion(ROUTE_SHOWS_TV, "search"))
        assertEquals(NavMotion.PUSH, navMotion("search", ROUTE_SHOWS_TV))
        assertEquals(NavMotion.PUSH, navMotion(ROUTE_ANIME, "detail/1"))
        assertEquals(NavMotion.PUSH, navMotion("shows/{kind}/{id}", "search"))
        assertEquals(NavMotion.PUSH, navMotion(ROUTE_SHOWS_MOVIE, "settings"))
        assertEquals(NavMotion.PUSH, navMotion(null, ROUTE_ANIME))
    }
}
