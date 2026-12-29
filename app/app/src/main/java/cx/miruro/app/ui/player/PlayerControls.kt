package cx.miruro.app.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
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
        horizontalArrangement = Arrangement.spacedBy(if (compact) 1.dp else 3.dp)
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
    ringDiameter: Dp = PlayerDimens.SeekSkipRing
) {
    val description = seekStepDescription(seconds, forward)
    Box(
        modifier = modifier
            .size(PlayerDimens.SeekSkipTouchTarget)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = description
            },
        contentAlignment = Alignment.Center
    ) {
        Box(modifier = Modifier.size(ringDiameter), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val strokeWidth = 1.1.dp.toPx()
                val radius = (size.minDimension - strokeWidth * 2f - 1.dp.toPx()) / 2f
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
                val arrowLength = 3.dp.toPx()
                val arrowWidth = 2.4.dp.toPx()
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
                style = MaterialTheme.typography.labelSmall,
                fontSize = 11.sp,
                fontWeight = FontWeight.Normal
            )
        }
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
