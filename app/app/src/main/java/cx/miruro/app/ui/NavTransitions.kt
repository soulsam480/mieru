package cx.miruro.app.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation.NavBackStackEntry

/**
 * What kind of motion a navigation change should use. Section tabs crossfade in place, the player
 * fades quickly through its orientation change, and pushed pages use a short shared-axis slide.
 * Keeping this explicit also replaces navigation-compose's default predictive-back scale-out,
 * which shrinks the leaving screen to the centre.
 */
internal enum class NavMotion { SECTION_FADE, PLAYER_FADE, PUSH }

internal fun navMotion(initialRoute: String?, targetRoute: String?): NavMotion = when {
    isPlayerRoute(initialRoute) || isPlayerRoute(targetRoute) -> NavMotion.PLAYER_FADE
    isSectionRoute(initialRoute) && isSectionRoute(targetRoute) -> NavMotion.SECTION_FADE
    else -> NavMotion.PUSH
}

internal fun isSectionRoute(route: String?): Boolean =
    route == ROUTE_ANIME || route == ROUTE_SHOWS_TV || route == ROUTE_SHOWS_MOVIE

internal fun isPlayerRoute(route: String?): Boolean =
    route == ROUTE_PLAYER || route == ROUTE_EMBED_PLAYER

private const val PUSH_IN_MS = 220
private const val PUSH_OUT_MS = 160
private const val POP_IN_MS = 220
private const val POP_OUT_MS = 200
private const val SECTION_FADE_MS = 180
private const val PLAYER_FADE_MS = 160
private const val PUSH_SLIDE_FRACTION = 6

private val easing = FastOutSlowInEasing

private fun AnimatedContentTransitionScope<NavBackStackEntry>.motion(): NavMotion =
    navMotion(initialState.destination.route, targetState.destination.route)

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.slateEnter(): EnterTransition =
    when (motion()) {
        NavMotion.SECTION_FADE -> fadeIn(tween(SECTION_FADE_MS, easing = easing))

        NavMotion.PLAYER_FADE -> fadeIn(tween(PLAYER_FADE_MS, easing = easing))

        NavMotion.PUSH ->
            fadeIn(tween(PUSH_IN_MS, easing = easing)) +
                slideInHorizontally(tween(PUSH_IN_MS, easing = easing)) { width ->
                    width / PUSH_SLIDE_FRACTION
                }
    }

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.slateExit(): ExitTransition =
    when (motion()) {
        NavMotion.SECTION_FADE -> fadeOut(tween(SECTION_FADE_MS, easing = easing))
        NavMotion.PLAYER_FADE -> fadeOut(tween(PLAYER_FADE_MS, easing = easing))
        NavMotion.PUSH -> fadeOut(tween(PUSH_OUT_MS, easing = easing))
    }

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.slatePopEnter(): EnterTransition =
    when (motion()) {
        NavMotion.SECTION_FADE -> fadeIn(tween(SECTION_FADE_MS, easing = easing))

        NavMotion.PLAYER_FADE -> fadeIn(tween(PLAYER_FADE_MS, easing = easing))

        NavMotion.PUSH ->
            fadeIn(tween(POP_IN_MS, easing = easing)) +
                slideInHorizontally(tween(POP_IN_MS, easing = easing)) { width ->
                    -width / PUSH_SLIDE_FRACTION
                }
    }

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.slatePopExit(): ExitTransition =
    when (motion()) {
        NavMotion.SECTION_FADE -> fadeOut(tween(SECTION_FADE_MS, easing = easing))

        NavMotion.PLAYER_FADE -> fadeOut(tween(PLAYER_FADE_MS, easing = easing))

        NavMotion.PUSH ->
            fadeOut(tween(POP_OUT_MS, easing = easing)) +
                slideOutHorizontally(tween(POP_OUT_MS, easing = easing)) { width ->
                    width / PUSH_SLIDE_FRACTION
                }
    }

/** Predictive-back follows the same slide/fade as a normal pop instead of shrinking to centre. */
internal fun AnimatedContentTransitionScope<NavBackStackEntry>.slatePredictivePopEnter(
    swipeEdge: Int
): EnterTransition = slatePopEnter()

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.slatePredictivePopExit(
    swipeEdge: Int
): ExitTransition = slatePopExit()
