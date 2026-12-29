package cx.miruro.app.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Flat white icon control with a 44dp touch target and disabled semantics. */
@Composable
internal fun PlayerFlatIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val interaction =
        if (enabled) {
            Modifier
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    this.contentDescription = contentDescription
                }
        } else {
            Modifier
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
                .semantics(mergeDescendants = true) {
                    this.contentDescription = contentDescription
                    role = Role.Button
                    disabled()
                }
        }
    Box(
        modifier = modifier
            .size(PlayerDimens.TouchTarget)
            .clip(CircleShape)
            .then(interaction),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) PlayerTokens.IconPrimary else PlayerTokens.Disabled,
            modifier = Modifier.size(22.dp)
        )
    }
}

/** Flat icon + label action for the bottom row; no pill background or border. */
@Composable
internal fun PlayerFlatAction(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    Row(
        modifier = modifier
            .heightIn(min = PlayerDimens.ActionRowHeight)
            .widthIn(min = PlayerDimens.TouchTarget)
            .clip(PlayerTokens.ChipShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            }
            .padding(horizontal = if (compact) 0.dp else 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 3.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = PlayerTokens.IconPrimary,
            modifier = Modifier.size(if (compact) 17.dp else 18.dp)
        )
        Text(
            label,
            color = PlayerTokens.IconPrimary,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Flat text action used by the Up Next card and failure panel. */
@Composable
internal fun PlayerFlatButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Color.White
) {
    Box(
        modifier = modifier
            .heightIn(min = PlayerDimens.TouchTarget)
            .clip(PlayerTokens.ChipShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = color,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun PauseGlyph(color: Color = Color.White, barWidth: Dp = 5.dp, barHeight: Dp = 26.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(2) {
            Box(
                Modifier
                    .size(width = barWidth, height = barHeight)
                    .background(color, RoundedCornerShape(1.dp))
            )
        }
    }
}

/** Bare white play/pause glyph; a white spinner replaces it while loading or buffering. */
@Composable
internal fun PlayerPlayPauseButton(
    controller: PlayerController,
    loading: Boolean,
    modifier: Modifier = Modifier
) {
    val label = if (controller.isPlaying) "Pause" else "Play"
    Box(
        modifier = modifier
            .size(64.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = controller::togglePlayPause)
            .semantics(mergeDescendants = true) {
                contentDescription = label
            },
        contentAlignment = Alignment.Center
    ) {
        when {
            // A stalled decoder is not a paused video: show that it is loading.
            loading || controller.isBuffering -> CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(36.dp)
            )

            controller.isPlaying -> PauseGlyph(color = Color.White)

            else -> Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(44.dp)
            )
        }
    }
}

/** Thin white outline ring with the ±step label for the center transport. */
@Composable
internal fun PlayerSeekByButton(
    seconds: Int,
    forward: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    diameter: Dp = 56.dp
) {
    val description = seekStepDescription(seconds, forward)
    Box(
        modifier = modifier
            .size(diameter)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = description
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val strokeWidth = 1.25.dp.toPx()
            val radius = (size.minDimension - strokeWidth * 2f - 2.dp.toPx()) / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val arcRect =
                Rect(
                    left = center.x - radius,
                    top = center.y - radius,
                    right = center.x + radius,
                    bottom = center.y + radius
                )
            val startAngle = if (forward) 20f else 160f
            val sweep = if (forward) 300f else -300f
            drawArc(
                color = Color.White,
                startAngle = startAngle,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = arcRect.topLeft,
                size = arcRect.size,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
            )
            val theta = Math.toRadians((startAngle + sweep).toDouble())
            val cosTheta = cos(theta).toFloat()
            val sinTheta = sin(theta).toFloat()
            val tipX = center.x + radius * cosTheta
            val tipY = center.y + radius * sinTheta
            val direction = if (forward) 1f else -1f
            val tangentX = -sinTheta * direction
            val tangentY = cosTheta * direction
            val arrowLength = 4.dp.toPx()
            val arrowWidth = 3.2.dp.toPx()
            val path =
                Path().apply {
                    moveTo(tipX + tangentX * arrowLength, tipY + tangentY * arrowLength)
                    lineTo(tipX - cosTheta * arrowWidth, tipY - sinTheta * arrowWidth)
                    lineTo(tipX + cosTheta * arrowWidth, tipY + sinTheta * arrowWidth)
                    close()
                }
            drawPath(path, color = Color.White)
        }
        Text(
            seconds.toString(),
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Normal
        )
    }
}

@Composable
internal fun PlayerCenterCluster(
    controller: PlayerController,
    loading: Boolean,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(0.62f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        PlayerSeekByButton(
            seconds = SEEK_STEP_SECONDS,
            forward = false,
            onClick = onSeekBack
        )
        PlayerPlayPauseButton(controller = controller, loading = loading)
        PlayerSeekByButton(
            seconds = SEEK_STEP_SECONDS,
            forward = true,
            onClick = onSeekForward
        )
    }
}

/** Vertical brightness slider matching the Figma left rail, bound to the gesture controller. */
@Composable
internal fun PlayerBrightnessRail(
    brightness: Float,
    showFill: Boolean = true,
    onBrightnessChange: (Float) -> Unit,
    onInteractionChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val fraction = if (showFill) brightnessFraction(brightness) else 0f
    val report = rememberUpdatedState(onBrightnessChange)
    val reportInteraction = rememberUpdatedState(onInteractionChanged)
    Box(
        modifier = modifier
            .width(48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "Brightness"
                stateDescription =
                    if (showFill) {
                        "${(fraction * 100f).roundToInt()}%"
                    } else {
                        "Not set"
                    }
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                setProgress { target ->
                    report.value(target.coerceIn(0f, 1f))
                    true
                }
            }
            .pointerInput(Unit) {
                val insetPx = 4.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    reportInteraction.value(true)
                    try {
                        report.value(
                            brightnessFractionForY(
                                y = down.position.y,
                                height = size.height.toFloat(),
                                insetPx = insetPx
                            )
                        )
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            report.value(
                                brightnessFractionForY(
                                    y = change.position.y,
                                    height = size.height.toFloat(),
                                    insetPx = insetPx
                                )
                            )
                        }
                    } finally {
                        reportInteraction.value(false)
                    }
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val inset = 4.dp.toPx()
            val trackWidth = 6.dp.toPx()
            val centerX = size.width / 2f
            val top = inset
            val bottom = size.height - inset
            val trackHeight = (bottom - top).coerceAtLeast(1f)
            val radius = CornerRadius(trackWidth / 2f, trackWidth / 2f)
            drawRoundRect(
                color = PlayerTokens.BrightnessTrack,
                topLeft = Offset(centerX - trackWidth / 2f, top),
                size = Size(trackWidth, trackHeight),
                cornerRadius = radius
            )
            val fillHeight = trackHeight * fraction
            if (fillHeight > 0f) {
                drawRoundRect(
                    color = PlayerTokens.BrightnessFill,
                    topLeft = Offset(centerX - trackWidth / 2f, bottom - fillHeight),
                    size = Size(trackWidth, fillHeight),
                    cornerRadius = radius
                )
            }
        }
    }
}

@Composable
internal fun PlayerLoadingOverlay(
    caption: String,
    modifier: Modifier = Modifier,
    showSpinner: Boolean = true
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (showSpinner) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(32.dp)
            )
        }
        Box(
            modifier = Modifier
                .clip(PlayerTokens.ChipShape)
                .background(PlayerTokens.ScrimChip)
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(
                caption,
                color = PlayerTokens.IconPrimary,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

/** Caption for the loading/buffering overlay; null means there is nothing loading. */
internal fun playerLoadingLabel(loading: Boolean, hasStream: Boolean, buffering: Boolean): String? =
    when {
        loading && !hasStream -> "Resolving sources…"
        loading || buffering -> "Buffering"
        else -> null
    }
