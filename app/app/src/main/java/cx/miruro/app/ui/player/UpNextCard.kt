package cx.miruro.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

/**
 * Shown when an episode reaches its end and another one follows. The countdown lives in the
 * caller: this is just the card, so the screen decides when it loads the next episode.
 */
@Composable
internal fun UpNextCard(
    secondsLeft: Int,
    nextEpisode: Int?,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit,
    /** Overrides "EP n" for TV episodes, e.g. "S2 E1". */
    nextLabel: String? = null,
    artworkUrl: String? = null,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val targetLabel = upNextTargetLabel(nextLabel, nextEpisode)
    Box(
        modifier = modifier
            .widthIn(max = if (compact) 420.dp else 340.dp)
            .clip(PlayerTokens.PanelShape)
            .background(PlayerTokens.PanelSurface)
            .padding(if (compact) 10.dp else 14.dp)
    ) {
        if (compact) {
            Column {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    UpNextArtwork(
                        artworkUrl = artworkUrl,
                        width = 64.dp,
                        height = 36.dp,
                        corner = 8.dp
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        UpNextEyebrow()
                        Text(
                            upNextCountdownLabel(secondsLeft),
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (targetLabel != null) {
                            UpNextTarget(targetLabel)
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PlayerFlatButton(
                            label = "Play now",
                            onClick = onPlayNow,
                            color = PlayerTokens.Accent
                        )
                        PlayerFlatButton(
                            label = "Cancel",
                            onClick = onCancel,
                            color = PlayerTokens.IconSecondary
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                UpNextCountdownBar(secondsLeft)
            }
        } else {
            Column {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    UpNextArtwork(
                        artworkUrl = artworkUrl,
                        width = 96.dp,
                        height = 54.dp,
                        corner = 12.dp
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        UpNextEyebrow()
                        Text(
                            upNextCountdownLabel(secondsLeft),
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (targetLabel != null) {
                            UpNextTarget(targetLabel)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                UpNextCountdownBar(secondsLeft)
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PlayerFlatButton(
                        label = "Play now",
                        onClick = onPlayNow,
                        color = PlayerTokens.Accent
                    )
                    PlayerFlatButton(
                        label = "Cancel",
                        onClick = onCancel,
                        color = PlayerTokens.IconSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun UpNextArtwork(artworkUrl: String?, width: Dp, height: Dp, corner: Dp) {
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .clip(RoundedCornerShape(corner))
            .background(Color.White.copy(alpha = 0.08f))
    ) {
        if (artworkUrl != null) {
            AsyncImage(
                model = artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun UpNextEyebrow() {
    Text(
        "UP NEXT",
        color = PlayerTokens.IconSecondary,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.2.sp
    )
}

@Composable
private fun UpNextTarget(targetLabel: String) {
    Text(
        "$targetLabel · starts on its own",
        color = PlayerTokens.IconSecondary,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun UpNextCountdownBar(secondsLeft: Int) {
    val fraction = upNextCountdownFraction(secondsLeft)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(PlayerTokens.PillShape)
            .background(Color.White.copy(alpha = 0.16f))
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            }
    ) {
        if (fraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(PlayerTokens.Accent)
            )
        }
    }
}

/** How long the card waits before the next episode starts on its own. */
internal const val UP_NEXT_COUNTDOWN_SECONDS = 5

/** Seconds still to wait after [elapsedTicks] one-second ticks. Never negative. */
internal fun upNextRemainingSeconds(elapsedTicks: Int): Int =
    (UP_NEXT_COUNTDOWN_SECONDS - elapsedTicks).coerceAtLeast(0)

/** "Next episode in 5…" */
internal fun upNextCountdownLabel(secondsLeft: Int): String =
    "Next episode in ${secondsLeft.coerceAtLeast(0)}…"

/** How much of the five-second countdown has elapsed, from 0 to 1. */
internal fun upNextCountdownFraction(secondsLeft: Int): Float {
    val clamped = secondsLeft.coerceIn(0, UP_NEXT_COUNTDOWN_SECONDS)
    return (UP_NEXT_COUNTDOWN_SECONDS - clamped).toFloat() / UP_NEXT_COUNTDOWN_SECONDS
}

/** Target label on the card: the TV season/episode label or "EP n" for anime episodes. */
internal fun upNextTargetLabel(nextLabel: String?, nextEpisode: Int?): String? =
    nextLabel ?: nextEpisode?.let { "EP $it" }
