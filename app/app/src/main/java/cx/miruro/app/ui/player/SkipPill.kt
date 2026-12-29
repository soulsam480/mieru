package cx.miruro.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cx.miruro.app.data.SkipTime
import cx.miruro.app.data.windowAt

/**
 * The "Skip Intro" / "Skip Outro" pill. It is drawn outside the auto-hiding chrome so it stays
 * visible while the rest of the controls are gone.
 *
 * The ticker updates the position four times a second, so [positionMs] is read here instead of in
 * [PlayerScreen]: only this pill recomposes, not the whole player.
 */
@Composable
internal fun SkipPill(
    windows: List<SkipTime>,
    positionMs: () -> Long,
    onClick: (SkipTime) -> Unit,
    modifier: Modifier = Modifier
) {
    if (windows.isEmpty()) return
    val window = windows.windowAt(positionMs()) ?: return

    Row(
        modifier = modifier
            .heightIn(min = PlayerDimens.TouchTarget)
            .clip(PlayerTokens.PillShape)
            .background(PlayerTokens.SkipAccent.copy(alpha = 0.96f))
            .clickable(role = Role.Button, onClick = { onClick(window) })
            .semantics(mergeDescendants = true) {
                contentDescription = window.label
            }
            .padding(start = 16.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            window.label,
            color = PlayerTokens.Ink,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        Icon(
            PlayerIcons.ChevronRight,
            contentDescription = null,
            tint = PlayerTokens.Ink,
            modifier = Modifier.size(18.dp)
        )
    }
}

/** Keeps the automatic seek to one per window per episode, so it never loops. */
internal class SkipAutoSkipper {
    private var episode: Int = Int.MIN_VALUE
    private val consumed = mutableSetOf<Long>()

    /** True only the first time [window] is seen for [episode]. */
    fun consume(episode: Int, window: SkipTime): Boolean {
        if (episode != this.episode) {
            this.episode = episode
            consumed.clear()
        }
        return consumed.add(window.startMs)
    }
}
