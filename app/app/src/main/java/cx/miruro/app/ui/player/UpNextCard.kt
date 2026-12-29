package cx.miruro.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
    val fraction = upNextCountdownFraction(secondsLeft)
    val cardPadding = if (compact) 10.dp else 14.dp
    val rowSpacing = if (compact) 8.dp else 12.dp
    val sectionSpacing = if (compact) 8.dp else 12.dp
    val artworkWidth = if (compact) 72.dp else 96.dp
    val artworkHeight = if (compact) 40.dp else 54.dp
    Box(
        modifier = modifier
            .widthIn(max = 340.dp)
            .clip(PlayerTokens.CardShape)
            .background(PlayerTokens.GlassSurfaceStrong)
            .border(1.dp, PlayerTokens.GlassBorder, PlayerTokens.CardShape)
            .padding(cardPadding)
    ) {
        Column {
            Row(
                horizontalArrangement = Arrangement.spacedBy(rowSpacing),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(width = artworkWidth, height = artworkHeight)
                        .clip(RoundedCornerShape(if (compact) 10.dp else 12.dp))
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
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        "UP NEXT",
                        color = PlayerTokens.IconSecondary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.2.sp
                    )
                    Text(
                        upNextCountdownLabel(secondsLeft),
                        color = Color.White,
                        style =
                            if (compact) {
                                MaterialTheme.typography.titleSmall
                            } else {
                                MaterialTheme.typography.titleMedium
                            },
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val targetLabel = upNextTargetLabel(nextLabel, nextEpisode)
                    if (targetLabel != null) {
                        Text(
                            "$targetLabel · starts on its own",
                            color = PlayerTokens.IconSecondary,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(Modifier.height(sectionSpacing))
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
            Spacer(Modifier.height(sectionSpacing))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlayerPillButton(
                    label = "Play now",
                    onClick = onPlayNow,
                    tone = PlayerButtonTone.Light
                )
                PlayerPillButton(
                    label = "Cancel",
                    onClick = onCancel,
                    tone = PlayerButtonTone.Glass
                )
            }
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
