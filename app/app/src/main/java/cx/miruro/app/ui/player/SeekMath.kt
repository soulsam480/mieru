package cx.miruro.app.ui.player

import cx.miruro.app.data.SkipTime
import kotlin.math.roundToLong

/** Shared seek step used by double-tap, the center cluster and the screen feedback. */
internal const val SEEK_STEP_SECONDS = 10
internal const val SEEK_STEP_MILLIS = SEEK_STEP_SECONDS * 1_000L

/** A skip window expressed as fractions of the total duration, for seeking markers. */
internal data class SeekMarkerRange(val startFraction: Float, val endFraction: Float)

/** Accessible label for the ±step center control; label and description share [seconds]. */
internal fun seekStepDescription(seconds: Int, forward: Boolean): String =
    if (forward) "Forward $seconds seconds" else "Rewind $seconds seconds"

/** Fraction 0..1 on the track for a horizontal pointer [x], respecting the track inset. */
internal fun seekFractionForX(x: Float, width: Float, insetPx: Float): Float {
    val trackWidth = (width - insetPx * 2f).coerceAtLeast(1f)
    return ((x - insetPx) / trackWidth).coerceIn(0f, 1f)
}

/** Pixel position of the thumb for a fraction on a track of [width] with [insetPx] each side. */
internal fun seekThumbX(fraction: Float, width: Float, insetPx: Float): Float {
    val trackWidth = (width - insetPx * 2f).coerceAtLeast(0f)
    return insetPx + trackWidth * fraction.coerceIn(0f, 1f)
}

/** Playback milliseconds for a scrub fraction, clamped to the known duration. */
internal fun seekPositionMs(fraction: Float, durationMs: Long): Long {
    if (durationMs <= 0L) return 0L
    return (durationMs * fraction.coerceIn(0f, 1f)).roundToLong().coerceIn(0L, durationMs)
}

/** Buffered portion of the timeline as a fraction 0..1. */
internal fun seekBufferedFraction(bufferedPositionMs: Long, durationMs: Long): Float {
    if (durationMs <= 0L) return 0f
    return (bufferedPositionMs.coerceIn(0L, durationMs).toFloat() / durationMs).coerceIn(0f, 1f)
}

/** Skip windows clipped to the known duration as track fractions; invalid windows are dropped. */
internal fun skipMarkerRanges(skipTimes: List<SkipTime>, durationMs: Long): List<SeekMarkerRange> {
    if (durationMs <= 0L) return emptyList()
    return skipTimes.mapNotNull { window ->
        if (window.endMs <= 0L || window.startMs >= durationMs || window.endMs <= window.startMs) {
            null
        } else {
            val start =
                (window.startMs.coerceAtLeast(0L).toFloat() / durationMs).coerceIn(0f, 1f)
            val end =
                (window.endMs.coerceAtMost(durationMs).toFloat() / durationMs).coerceIn(0f, 1f)
            if (end > start) SeekMarkerRange(start, end) else null
        }
    }
}
