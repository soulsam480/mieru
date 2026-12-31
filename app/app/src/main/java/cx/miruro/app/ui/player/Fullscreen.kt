package cx.miruro.app.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal fun Context.findActivity(): Activity? {
    var candidate = this
    while (candidate is ContextWrapper) {
        if (candidate is Activity) return candidate
        candidate = candidate.baseContext
    }
    return null
}

/** Hides the system bars with transient swipe bars and dark icons; safe to call repeatedly. */
internal fun applyImmersiveFullscreen(activity: Activity, view: View) {
    val controller = WindowCompat.getInsetsController(activity.window, view)
    controller.isAppearanceLightStatusBars = false
    controller.isAppearanceLightNavigationBars = false
    controller.systemBarsBehavior =
        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    controller.hide(WindowInsetsCompat.Type.systemBars())
}

/**
 * Immersive playback: hide the system bars and rotate to landscape while this stays composed.
 * Restores the orientation that was requested before playback and the system bars on dispose.
 */
@Composable
internal fun FullscreenEffect() {
    val activity = LocalContext.current.findActivity() ?: return
    val view = LocalView.current

    DisposableEffect(activity, view) {
        val previousOrientation = activity.requestedOrientation
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, view)
        val previousLightStatusBars = controller.isAppearanceLightStatusBars
        val previousLightNavigationBars = controller.isAppearanceLightNavigationBars
        applyImmersiveFullscreen(activity, view)
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

        onDispose {
            if (!activity.isDestroyed) {
                val restored = WindowCompat.getInsetsController(window, view)
                restored.show(WindowInsetsCompat.Type.systemBars())
                restored.isAppearanceLightStatusBars = previousLightStatusBars
                restored.isAppearanceLightNavigationBars = previousLightNavigationBars
                activity.requestedOrientation = previousOrientation
            }
        }
    }
}
