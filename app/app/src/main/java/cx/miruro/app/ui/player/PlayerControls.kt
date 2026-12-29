package cx.miruro.app.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/** The button tones used by the glass UI; text-only is the quiet back action. */
internal enum class PlayerButtonTone { Accent, Light, Glass, TextOnly }

/** Circular glass icon control with a 44dp minimum touch target and disabled semantics. */
@Composable
internal fun PlayerGlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    diameter: Dp = PlayerDimens.TouchTarget,
    iconSize: Dp = 22.dp
) {
    val shape = CircleShape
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
            .size(diameter)
            .clip(shape)
            .background(
                if (enabled) {
                    PlayerTokens.GlassSurface
                } else {
                    PlayerTokens.GlassSurface.copy(
                        alpha = 0.45f
                    )
                }
            )
            .border(
                width = 1.dp,
                color = if (active && enabled) PlayerTokens.Accent else PlayerTokens.GlassBorder,
                shape = shape
            )
            .then(interaction),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) PlayerTokens.IconPrimary else PlayerTokens.Disabled,
            modifier = Modifier.size(iconSize)
        )
    }
}

/** Compact glass text chip for stateful controls such as quality and speed. */
@Composable
internal fun PlayerGlassTextButton(
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    minimumWidth: Dp = PlayerDimens.TouchTarget,
    minimumHeight: Dp = PlayerDimens.TouchTarget
) {
    Box(
        modifier = modifier
            .heightIn(min = minimumHeight)
            .widthIn(min = minimumWidth)
            .clip(PlayerTokens.PillShape)
            .background(PlayerTokens.GlassSurface)
            .border(
                width = 1.dp,
                color = if (active) PlayerTokens.Accent else PlayerTokens.GlassBorder,
                shape = PlayerTokens.PillShape
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = PlayerTokens.IconPrimary,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/** Pill text action used by the Up Next card, failure card and other overlay prompts. */
@Composable
internal fun PlayerPillButton(
    label: String,
    onClick: () -> Unit,
    tone: PlayerButtonTone,
    modifier: Modifier = Modifier,
    minimumHeight: Dp = PlayerDimens.TouchTarget
) {
    val background =
        when (tone) {
            PlayerButtonTone.Accent -> PlayerTokens.Accent
            PlayerButtonTone.Light -> Color.White
            PlayerButtonTone.Glass -> PlayerTokens.GlassSurface
            PlayerButtonTone.TextOnly -> Color.Transparent
        }
    val contentColor =
        when (tone) {
            PlayerButtonTone.Accent -> Color.White
            PlayerButtonTone.Light -> PlayerTokens.Ink
            PlayerButtonTone.Glass -> PlayerTokens.IconPrimary
            PlayerButtonTone.TextOnly -> PlayerTokens.IconSecondary
        }
    val horizontalPadding = if (tone == PlayerButtonTone.TextOnly) 10.dp else 12.dp
    Box(
        modifier = modifier
            .heightIn(min = minimumHeight)
            .clip(PlayerTokens.PillShape)
            .background(background)
            .then(
                if (tone == PlayerButtonTone.Glass) {
                    Modifier.border(1.dp, PlayerTokens.GlassBorder, PlayerTokens.PillShape)
                } else {
                    Modifier
                }
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = contentColor,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
internal fun PauseGlyph(color: Color = Color.White, barWidth: Dp = 5.dp, barHeight: Dp = 22.dp) {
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

/** Large white play/pause disc; a dark spinner replaces the glyph while buffering. */
@Composable
internal fun PlayerPlayPauseButton(
    controller: PlayerController,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val diameter = if (compact) 64.dp else 72.dp
    val label = if (controller.isPlaying) "Pause" else "Play"
    Box(
        modifier = modifier
            .size(diameter)
            .clip(CircleShape)
            .background(Color.White)
            .clickable(role = Role.Button, onClick = controller::togglePlayPause)
            .semantics(mergeDescendants = true) {
                contentDescription = label
            },
        contentAlignment = Alignment.Center
    ) {
        when {
            // A stalled decoder is not a paused video: show that it is loading.
            controller.isBuffering -> CircularProgressIndicator(
                color = PlayerTokens.Ink,
                strokeWidth = 3.dp,
                modifier = Modifier.size(if (compact) 28.dp else 32.dp)
            )

            controller.isPlaying -> PauseGlyph(
                color = PlayerTokens.Ink,
                barWidth = if (compact) 4.dp else 5.dp,
                barHeight = if (compact) 20.dp else 22.dp
            )

            else -> Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = PlayerTokens.Ink,
                modifier = Modifier.size(if (compact) 38.dp else 42.dp)
            )
        }
    }
}

/** Glass circular-arrow disc for the center cluster's ±step controls. */
@Composable
internal fun PlayerSeekByButton(
    seconds: Int,
    forward: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    diameter: Dp = 52.dp
) {
    val description = seekStepDescription(seconds, forward)
    Box(
        modifier = modifier
            .size(diameter)
            .clip(CircleShape)
            .background(PlayerTokens.GlassSurface)
            .border(1.dp, PlayerTokens.GlassBorder, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = description
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val strokeWidth = 1.8.dp.toPx()
            val radius = (size.minDimension - strokeWidth * 2f - 4.dp.toPx()) / 2f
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
            val arrowLength = 4.5.dp.toPx()
            val arrowWidth = 3.8.dp.toPx()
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
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
internal fun PlayerCenterCluster(
    controller: PlayerController,
    compact: Boolean,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sideSize = if (compact) 48.dp else 52.dp
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 20.dp)
    ) {
        PlayerSeekByButton(
            seconds = SEEK_STEP_SECONDS,
            forward = false,
            onClick = onSeekBack,
            diameter = sideSize
        )
        PlayerPlayPauseButton(controller = controller, compact = compact)
        PlayerSeekByButton(
            seconds = SEEK_STEP_SECONDS,
            forward = true,
            onClick = onSeekForward,
            diameter = sideSize
        )
    }
}

/** Matching glass spinner used while resolving sources and while buffering chrome is hidden. */
@Composable
internal fun PlayerSpinner(modifier: Modifier = Modifier, diameter: Dp = 56.dp) {
    Box(
        modifier = modifier
            .size(diameter)
            .clip(CircleShape)
            .background(PlayerTokens.GlassSurface)
            .border(1.dp, PlayerTokens.GlassBorder, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(
            color = Color.White,
            strokeWidth = 3.dp,
            modifier = Modifier.size(diameter / 2)
        )
    }
}

@Composable
internal fun PlayerLoadingOverlay(caption: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PlayerSpinner()
        Box(
            modifier = Modifier
                .clip(PlayerTokens.PillShape)
                .background(PlayerTokens.GlassSurface)
                .border(1.dp, PlayerTokens.GlassBorder, PlayerTokens.PillShape)
                .padding(horizontal = 12.dp, vertical = 6.dp)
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
