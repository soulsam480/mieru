package cx.miruro.app.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cx.miruro.app.data.SkipTime
import kotlin.math.roundToInt

/**
 * Hairline seek bar drawn on a Canvas: buffered range, skip window ticks, accent progress,
 * scrub thumb and timestamp tooltip, with a 48dp touch strip and accessible state.
 */
@Composable
internal fun PlayerSeekBar(
    controller: PlayerController,
    skipTimes: List<SkipTime>,
    modifier: Modifier = Modifier,
    onScrubbingChanged: (Boolean) -> Unit = {}
) {
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    val reportScrubbing = rememberUpdatedState(onScrubbingChanged)

    val durationMs = controller.durationMs
    val enabled = durationMs > 0L
    val positionMs =
        if (durationMs >
            0L
        ) {
            controller.positionMs.coerceIn(0L, durationMs).coerceAtLeast(0L)
        } else {
            0L
        }
    val activeFraction =
        when {
            isScrubbing -> scrubFraction.coerceIn(0f, 1f)
            enabled -> (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
            else -> 0f
        }
    val displayedPositionMs =
        if (isScrubbing) seekPositionMs(scrubFraction, durationMs) else positionMs
    val bufferedFraction = seekBufferedFraction(controller.bufferedPositionMs, durationMs)
    val markers = skipMarkerRanges(skipTimes, durationMs)
    val insetPx = with(LocalDensity.current) { 8.dp.toPx() }

    Column(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(PlayerDimens.SeekTouchHeight)
                .semantics(mergeDescendants = true) {
                    contentDescription = "Seek"
                    stateDescription =
                        "${formatPlaybackTime(displayedPositionMs)} of " +
                        formatPlaybackTime(durationMs)
                    if (enabled) {
                        progressBarRangeInfo = ProgressBarRangeInfo(activeFraction, 0f..1f)
                        setProgress { target ->
                            val targetMs = seekPositionMs(target, durationMs)
                            controller.seekTo(targetMs)
                            controller.refreshPosition()
                            true
                        }
                    } else {
                        disabled()
                    }
                }
        ) {
            val widthPx = constraints.maxWidth.toFloat()
            val heightPx = with(LocalDensity.current) { PlayerDimens.SeekTouchHeight.toPx() }
            val trackY = heightPx * 0.68f
            val trackHeightPx = with(LocalDensity.current) { 3.dp.toPx() }
            val thumbX = seekThumbX(activeFraction, widthPx, insetPx)

            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(enabled, durationMs) {
                        if (!enabled) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        } else {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                isScrubbing = true
                                reportScrubbing.value(true)
                                scrubFraction =
                                    seekFractionForX(
                                        down.position.x,
                                        size.width.toFloat(),
                                        insetPx
                                    )
                                var completed = false
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change =
                                            event.changes.firstOrNull { it.id == down.id } ?: break
                                        change.consume()
                                        if (!change.pressed) {
                                            completed = true
                                            break
                                        }
                                        scrubFraction =
                                            seekFractionForX(
                                                change.position.x,
                                                size.width.toFloat(),
                                                insetPx
                                            )
                                    }
                                } finally {
                                    isScrubbing = false
                                    reportScrubbing.value(false)
                                }
                                if (completed) {
                                    controller.seekTo(
                                        seekPositionMs(scrubFraction, durationMs)
                                    )
                                    controller.refreshPosition()
                                }
                            }
                        }
                    }
            ) {
                val start = insetPx
                val trackWidth = (size.width - insetPx * 2f).coerceAtLeast(1f)
                val radius = CornerRadius(trackHeightPx / 2f, trackHeightPx / 2f)
                val top = trackY - trackHeightPx / 2f
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.24f),
                    topLeft = Offset(start, top),
                    size = Size(trackWidth, trackHeightPx),
                    cornerRadius = radius
                )
                if (bufferedFraction > 0f) {
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.46f),
                        topLeft = Offset(start, top),
                        size = Size(trackWidth * bufferedFraction, trackHeightPx),
                        cornerRadius = radius
                    )
                }
                markers.forEach { marker ->
                    val markerStart = start + trackWidth * marker.startFraction
                    val markerEnd = start + trackWidth * marker.endFraction
                    val markerY = top + trackHeightPx + 4.dp.toPx()
                    drawLine(
                        color = PlayerTokens.SkipAccent.copy(alpha = 0.85f),
                        start = Offset(markerStart, markerY),
                        end = Offset(markerEnd, markerY),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
                if (activeFraction > 0f) {
                    drawRoundRect(
                        color = PlayerTokens.Accent,
                        topLeft = Offset(start, top),
                        size = Size(trackWidth * activeFraction, trackHeightPx),
                        cornerRadius = radius
                    )
                }
                val thumbRadius = if (isScrubbing) 6.dp.toPx() else 3.dp.toPx()
                drawCircle(
                    color = Color.White,
                    radius = thumbRadius,
                    center = Offset(start + trackWidth * activeFraction, trackY)
                )
            }

            if (isScrubbing && enabled) {
                val tooltipText = formatPlaybackTime(seekPositionMs(scrubFraction, durationMs))
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(
                                constraints.copy(minWidth = 0, minHeight = 0)
                            )
                            layout(constraints.maxWidth, placeable.height) {
                                val maxX = (constraints.maxWidth - placeable.width).coerceAtLeast(0)
                                val x =
                                    (thumbX - placeable.width / 2f)
                                        .roundToInt()
                                        .coerceIn(0, maxX)
                                placeable.place(x, 0)
                            }
                        }
                        .clip(RoundedCornerShape(8.dp))
                        .background(PlayerTokens.GlassSurfaceStrong)
                        .border(1.dp, PlayerTokens.GlassBorder, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        tooltipText,
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                formatPlaybackTime(displayedPositionMs),
                color = Color.White.copy(alpha = 0.9f),
                style = MaterialTheme.typography.labelSmall
            )
            Text(
                formatRemainingTime(displayedPositionMs, durationMs),
                color = Color.White.copy(alpha = 0.9f),
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}
