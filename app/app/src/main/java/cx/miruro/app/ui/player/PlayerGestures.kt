package cx.miruro.app.ui.player

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.withTimeoutOrNull

/** Which third of the screen a vertical drag started in. */
private enum class DragEdge { None, Left, Right }

internal enum class GestureKind { Brightness, Volume }

internal data class GestureHud(val kind: GestureKind, val fraction: Float)

/** Which third of the screen was tapped. */
internal enum class ScreenZone { Left, Center, Right }

/** "−10s" / "+10s" feedback after a double tap. */
internal data class SeekFeedback(val seconds: Int)

internal const val MIN_BRIGHTNESS = 0.02f
private const val DEFAULT_BRIGHTNESS = 0.5f

/** Maps the vertical rail fraction (0 bottom, 1 top) to the per-window brightness value. */
internal fun brightnessForFraction(fraction: Float): Float =
    MIN_BRIGHTNESS + (1f - MIN_BRIGHTNESS) * fraction.coerceIn(0f, 1f)

/** Maps a per-window brightness value back to the rail fraction (0..1). */
internal fun brightnessFraction(brightness: Float): Float =
    ((brightness.coerceIn(MIN_BRIGHTNESS, 1f) - MIN_BRIGHTNESS) / (1f - MIN_BRIGHTNESS))
        .coerceIn(0f, 1f)

/** Fraction for a vertical pointer [y] on a rail of [height] with [insetPx] track ends. */
internal fun brightnessFractionForY(y: Float, height: Float, insetPx: Float): Float {
    val trackHeight = (height - insetPx * 2f).coerceAtLeast(1f)
    return (1f - (y - insetPx) / trackHeight).coerceIn(0f, 1f)
}

/** The centered brightness HUD and the vertical rail are mutually exclusive indicators. */
internal fun shouldShowBrightnessHud(chromeVisible: Boolean): Boolean = !chromeVisible

/** Drops a brightness HUD while the rail is on screen; leaves other gesture HUDs alone. */
internal fun visibleGestureHud(hud: GestureHud?, chromeVisible: Boolean): GestureHud? =
    if (chromeVisible && hud?.kind == GestureKind.Brightness) null else hud

/** Normalises the system 0..255 screen brightness setting to the per-window 0..1 range. */
internal fun brightnessFromSystemLevel(level: Int): Float =
    (level.coerceIn(0, 255) / 255f).coerceIn(MIN_BRIGHTNESS, 1f)

/**
 * Netflix-style screen gestures: drag up/down on the left third for brightness, on the right
 * third for volume. Brightness is per-window (it never touches the system setting).
 */
@Stable
internal class GestureController(context: Context) {

    private val activity = context.findActivity()
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val windowBrightnessOverride =
        activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f }
    private val systemBrightness =
        runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }
            .getOrNull()
            ?.let(::brightnessFromSystemLevel)

    var hud by mutableStateOf<GestureHud?>(null)
        private set
    var seekFeedback by mutableStateOf<SeekFeedback?>(null)
        private set
    var brightness by mutableFloatStateOf(
        windowBrightnessOverride ?: systemBrightness ?: DEFAULT_BRIGHTNESS
    )
        private set
    var brightnessKnown by mutableStateOf(
        windowBrightnessOverride != null || systemBrightness != null
    )
        private set

    private var dragEdge = DragEdge.None

    fun beginDrag(x: Float, screenWidth: Float) {
        dragEdge = when {
            x < screenWidth / 3f -> DragEdge.Left
            x > screenWidth * 2f / 3f -> DragEdge.Right
            else -> DragEdge.None
        }
    }

    /** [deltaFraction] is positive upwards. */
    fun drag(deltaFraction: Float, showBrightnessHud: Boolean) {
        when (dragEdge) {
            DragEdge.Left -> adjustBrightness(deltaFraction, showBrightnessHud)
            DragEdge.Right -> adjustVolume(deltaFraction)
            DragEdge.None -> Unit
        }
    }

    fun endDrag() {
        dragEdge = DragEdge.None
    }

    fun clearHud() {
        hud = null
    }

    fun showSeek(seconds: Int) {
        seekFeedback = SeekFeedback(seconds)
    }

    fun clearSeekFeedback() {
        seekFeedback = null
    }

    /** Give the brightness back to the system. Leaving our override in place dims the whole app. */
    fun releaseBrightness() {
        activity?.window?.let { window ->
            window.attributes =
                window.attributes.apply {
                    screenBrightness =
                        android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
        }
        brightness = systemBrightness ?: DEFAULT_BRIGHTNESS
        brightnessKnown = systemBrightness != null
        if (hud?.kind == GestureKind.Brightness) hud = null
    }

    /** Applies the same per-window brightness as the left-third drag from the visible rail. */
    fun setBrightnessFraction(fraction: Float) {
        applyBrightness(brightnessForFraction(fraction), showHud = false)
    }

    private fun adjustBrightness(deltaFraction: Float, showHud: Boolean) {
        applyBrightness(brightness + deltaFraction, showHud = showHud)
    }

    private fun applyBrightness(value: Float, showHud: Boolean) {
        brightness = value.coerceIn(MIN_BRIGHTNESS, 1f)
        brightnessKnown = true
        activity?.window?.let { window ->
            window.attributes =
                window.attributes.apply { screenBrightness = brightness }
        }
        hud =
            if (showHud) {
                GestureHud(GestureKind.Brightness, brightness)
            } else if (hud?.kind == GestureKind.Brightness) {
                null
            } else {
                hud
            }
    }

    private fun adjustVolume(deltaFraction: Float) {
        val maximum = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (maximum <= 0) return

        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val target = (current + deltaFraction * maximum).roundToInt().coerceIn(0, maximum)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        hud = GestureHud(GestureKind.Volume, target.toFloat() / maximum)
    }
}

@Composable
internal fun Modifier.playerGestures(
    gestures: GestureController,
    onTap: () -> Unit,
    onDoubleTap: (ScreenZone) -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    chromeVisible: () -> Boolean
): Modifier {
    // Rebuild the detectors after a rotation: otherwise the zone maths keep using the old bounds.
    val orientation = androidx.compose.ui.platform.LocalConfiguration.current.orientation
    return playerGestureModifier(
        gestures = gestures,
        onTap = onTap,
        onDoubleTap = onDoubleTap,
        onHoldStart = onHoldStart,
        onHoldEnd = onHoldEnd,
        chromeVisible = chromeVisible,
        orientationKey = orientation
    )
}

private fun Modifier.playerGestureModifier(
    gestures: GestureController,
    onTap: () -> Unit,
    onDoubleTap: (ScreenZone) -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    chromeVisible: () -> Boolean,
    orientationKey: Int
): Modifier = this
    .pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragStart = { offset -> gestures.beginDrag(offset.x, size.width.toFloat()) },
            onDragEnd = { gestures.endDrag() },
            onDragCancel = { gestures.endDrag() }
        ) { change, dragAmount ->
            change.consume()
            // Use the short side so the gesture feels the same in portrait and landscape.
            val span = minOf(size.width, size.height).toFloat().coerceAtLeast(1f)
            gestures.drag(
                -dragAmount / span,
                showBrightnessHud = shouldShowBrightnessHud(chromeVisible())
            )
        }
    }
    .pointerInput(Unit) {
        detectTapGestures(
            onTap = { onTap() },
            onDoubleTap = { offset ->
                val width = size.width.toFloat()
                onDoubleTap(
                    when {
                        offset.x < width / 3f -> ScreenZone.Left
                        offset.x > width * 2f / 3f -> ScreenZone.Right
                        else -> ScreenZone.Center
                    }
                )
            },
            // Only there to stop a hold from also counting as a tap; the hold itself is timed
            // below so that it has a release to restore the speed on.
            onLongPress = {}
        )
    }
    .pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // A child control (seek bar, chrome button) already consumed this press: not a hold.
            if (down.isConsumed) return@awaitEachGesture

            // Wait out the platform long-press timeout while the finger stays put. A lift, a
            // drag or a consumed gesture ends the wait before the timeout and is not a hold.
            val stoppedEarly = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var still = true
                while (still) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id }
                    still =
                        change != null &&
                        change.pressed &&
                        !change.isConsumed &&
                        (change.position - down.position).getDistance() <=
                        viewConfiguration.touchSlop
                }
                true
            }
            if (stoppedEarly != null) return@awaitEachGesture

            onHoldStart()
            // Hold until the finger lifts; losing the pointer counts as a release too.
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
            }
            onHoldEnd()
        }
    }

@Composable
internal fun GestureHudOverlay(hud: GestureHud?) {
    if (hud == null) return

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .width(190.dp)
                .clip(PlayerTokens.ChipShape)
                .background(PlayerTokens.ScrimChip)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                when (hud.kind) {
                    GestureKind.Brightness -> "Brightness"
                    GestureKind.Volume -> "Volume"
                },
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            LinearProgressIndicator(
                progress = { hud.fraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = PlayerTokens.Accent,
                trackColor = Color.White.copy(alpha = 0.25f)
            )
        }
    }
}

@Composable
internal fun SeekFeedbackOverlay(feedback: SeekFeedback?, alignment: Alignment) {
    if (feedback == null) return

    Box(Modifier.fillMaxSize(), contentAlignment = alignment) {
        Text(
            (if (feedback.seconds < 0) "−" else "+") + "${kotlin.math.abs(feedback.seconds)}s",
            color = Color.White,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(PlayerTokens.ChipShape)
                .background(PlayerTokens.ScrimChip)
                .padding(horizontal = 20.dp, vertical = 10.dp)
        )
    }
}

/** "2× speed" pill while the video is being held down. */
@Composable
internal fun SpeedBoostOverlay(boosted: Boolean) {
    if (!boosted) return

    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(top = 72.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Text(
            "2× speed",
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(PlayerTokens.ChipShape)
                .background(PlayerTokens.ScrimChip)
                .padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}
