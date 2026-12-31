package cx.miruro.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cx.miruro.app.ui.PlayerColors
import cx.miruro.app.ui.SlateStrokes
import cx.miruro.app.ui.SlateTypography
import cx.miruro.app.ui.components.SlateIcons

/** Flat white icon control with a 44dp touch target and disabled semantics. */
@Composable
internal fun PlayerFlatIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconSize: Dp = 22.dp,
    tint: Color = PlayerTokens.IconPrimary,
    alignTop: Boolean = false
) {
    val interaction =
        if (enabled) {
            Modifier.clickable(role = Role.Button, onClick = onClick)
        } else {
            Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        }
    val shape = if (alignTop) RoundedCornerShape(0.dp) else CircleShape
    Box(
        modifier = modifier
            .size(PlayerDimens.TouchTarget)
            .clip(shape)
            .then(interaction)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
                if (!enabled) {
                    role = Role.Button
                    disabled()
                }
            },
        contentAlignment = if (alignTop) Alignment.TopCenter else Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else PlayerTokens.Disabled,
            modifier = Modifier.size(iconSize)
        )
    }
}

/** Flat icon + label action for the bottom row; top-aligned inside a full 44dp touch target. */
@Composable
internal fun PlayerFlatAction(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .heightIn(min = PlayerDimens.TouchTarget)
            .widthIn(min = PlayerDimens.TouchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = PlayerColors.White80,
            modifier = Modifier.size(14.dp)
        )
        Text(
            label,
            color = PlayerColors.White80,
            style = PlayerType.ActionLabel,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Prev/Next episode control for the bottom row; keeps its slot while disabled. */
@Composable
internal fun PlayerNavAction(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction =
        if (enabled) {
            Modifier.clickable(role = Role.Button, onClick = onClick)
        } else {
            Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        }
    Row(
        modifier = modifier
            .heightIn(min = PlayerDimens.TouchTarget)
            .widthIn(min = PlayerDimens.TouchTarget)
            .then(interaction)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
                if (!enabled) {
                    role = Role.Button
                    disabled()
                }
            },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        val color = if (enabled) PlayerColors.White90 else PlayerTokens.Disabled
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(14.dp)
        )
        Text(
            label,
            color = color,
            style = PlayerType.NavLabel,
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
            style = SlateTypography.PrimaryButtonLabel,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun PauseGlyph(
    color: Color = Color.White,
    barWidth: Dp = 5.dp,
    barHeight: Dp = 26.dp,
    gap: Dp = 4.dp
) {
    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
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
                color = PlayerColors.White,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(36.dp)
            )

            controller.isPlaying -> PauseGlyph(
                color = PlayerColors.White,
                barWidth = 10.dp,
                barHeight = 38.dp,
                gap = 8.dp
            )

            else -> Icon(
                SlateIcons.Play,
                contentDescription = null,
                tint = PlayerColors.White,
                modifier = Modifier.size(54.dp)
            )
        }
    }
}

/** Thin ring with the ±step label for the center transport; 44dp ring, 48dp touch target. */
@Composable
internal fun PlayerSeekByButton(
    seconds: Int,
    forward: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    ringDiameter: Dp = PlayerDimens.SeekSkipRing
) {
    val description = seekStepDescription(seconds, forward)
    val label = if (forward) "+$seconds" else "-$seconds"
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
        Box(
            modifier = Modifier
                .size(ringDiameter)
                .clip(CircleShape)
                .border(SlateStrokes.FocusBorder, PlayerColors.White55, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(label, color = PlayerColors.White, style = PlayerType.RingLabel)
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
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(46.dp)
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
                color = PlayerColors.White,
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
                color = PlayerColors.White,
                style = SlateTypography.SubtitleAction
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
