package cx.miruro.app.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import cx.miruro.app.data.SkipTime
import cx.miruro.app.ui.PlayerColors
import kotlin.math.roundToInt

private val SeekTrackCenterY = 36.dp
private val SeekTrackHeight = 2.dp
private val SeekKnobSize = 10.dp
private val SeekMarkerWidth = 2.dp
private val SeekMarkerHeight = 8.dp
private val SeekTextBottomPadding = 5.dp

/**
 * Hairline seek row: elapsed and remaining labels beside a 2dp track with buffered range, skip
 * window ticks, accent progress and a 10dp knob, inside a 48dp touch strip with scrub tooltip and
 * accessible state.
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
    val density = LocalDensity.current
    val insetPx = with(density) { 8.dp.toPx() }

    Row(
        modifier = modifier.fillMaxWidth().height(PlayerDimens.SeekTouchHeight),
        verticalAlignment = Alignment.Bottom
    ) {
        Text(
            formatPlaybackTime(displayedPositionMs),
            color = PlayerColors.White70,
            style = PlayerType.SeekLabel,
            maxLines = 1,
            modifier = Modifier.padding(bottom = SeekTextBottomPadding)
        )
        Spacer(Modifier.width(12.dp))
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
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
            val thumbX = seekThumbX(activeFraction, widthPx, insetPx)
            val trackYPx = with(density) { SeekTrackCenterY.toPx() }
            val trackHeightPx = with(density) { SeekTrackHeight.toPx() }
            val knobSizePx = with(density) { SeekKnobSize.toPx() }
            val markerWidthPx = with(density) { SeekMarkerWidth.toPx() }
            val markerHeightPx = with(density) { SeekMarkerHeight.toPx() }
            val markerRadiusPx = with(density) { 1.dp.toPx() }
            val tickFractions =
                buildList {
                    markers.forEach { marker ->
                        if (marker.startFraction > 0f) add(marker.startFraction)
                        if (marker.endFraction < 1f) add(marker.endFraction)
                    }
                }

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
                val top = trackYPx - trackHeightPx / 2f
                drawRoundRect(
                    color = PlayerTokens.SeekTrack,
                    topLeft = Offset(start, top),
                    size = Size(trackWidth, trackHeightPx),
                    cornerRadius = radius
                )
                if (bufferedFraction > 0f) {
                    drawRoundRect(
                        color = PlayerTokens.SeekBuffered,
                        topLeft = Offset(start, top),
                        size = Size(trackWidth * bufferedFraction, trackHeightPx),
                        cornerRadius = radius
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
                tickFractions.forEach { fraction ->
                    val x = start + trackWidth * fraction
                    drawRoundRect(
                        color = PlayerTokens.SeekMarker,
                        topLeft =
                            Offset(
                                x - markerWidthPx / 2f,
                                trackYPx - markerHeightPx / 2f
                            ),
                        size = Size(markerWidthPx, markerHeightPx),
                        cornerRadius = CornerRadius(markerRadiusPx, markerRadiusPx)
                    )
                }
                drawOval(
                    color = PlayerTokens.SeekKnob,
                    topLeft =
                        Offset(
                            thumbX - knobSizePx / 2f,
                            trackYPx - knobSizePx / 2f
                        ),
                    size = Size(knobSizePx, knobSizePx)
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
                        .background(PlayerTokens.ScrimChip)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        tooltipText,
                        color = PlayerColors.White,
                        style = PlayerType.SeekLabel
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            formatRemainingTime(displayedPositionMs, durationMs),
            color = PlayerColors.White70,
            style = PlayerType.SeekLabel,
            maxLines = 1,
            modifier = Modifier.padding(bottom = SeekTextBottomPadding)
        )
    }
}
