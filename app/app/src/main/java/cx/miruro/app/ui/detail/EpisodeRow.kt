package cx.miruro.app.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cx.miruro.app.data.Episode
import cx.miruro.app.data.displayTitle
import cx.miruro.app.ui.LocalSlateColors
import cx.miruro.app.ui.SlateRadii
import cx.miruro.app.ui.SlateTypography
import cx.miruro.app.ui.components.Artwork
import cx.miruro.app.ui.components.SlateIcons
import cx.miruro.app.ui.components.SlateProgressBar

@Composable
internal fun EpisodeRow(
    episode: Episode,
    fraction: Float?,
    released: Boolean,
    current: Boolean,
    onClick: () -> Unit,
    fallbackThumbUrl: String? = null
) {
    val date = episode.releaseDate()?.let(::shortDate)
    val subtitle =
        buildString {
            append("E")
            append(episode.number)
            if (released) {
                if (date != null) append(" · $date")
            } else {
                append(" · airs ${date ?: "soon"}")
            }
            progressPercent(fraction)?.let { append(" · $it%") }
        }
    SlateEpisodeRow(
        number = episode.number,
        title = episode.displayTitle() ?: "Episode ${episode.number}",
        subtitle = subtitle,
        thumbUrl = episode.thumbnailUrl,
        fallbackThumbUrl = fallbackThumbUrl,
        fraction = fraction,
        clickable = released,
        dimmed = !released,
        loading = false,
        current = current,
        onClick = onClick
    )
}

/** Shared 112×63 episode row; anime and TV detail differ only in their meta strings. */
@Composable
internal fun SlateEpisodeRow(
    number: Int,
    title: String,
    subtitle: String,
    thumbUrl: String?,
    fraction: Float?,
    clickable: Boolean,
    dimmed: Boolean,
    loading: Boolean,
    current: Boolean,
    onClick: () -> Unit,
    fallbackThumbUrl: String? = null
) {
    val colors = LocalSlateColors.current
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = clickable, role = Role.Button, onClick = onClick)
                .padding(vertical = 8.dp)
                .alpha(if (dimmed) 0.4f else 1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(width = 112.dp, height = 63.dp)) {
                Artwork(
                    model = thumbUrl,
                    contentDescription = null,
                    title = title,
                    modifier = Modifier.matchParentSize(),
                    shape = RoundedCornerShape(SlateRadii.EpisodeThumb),
                    fallbackModel = fallbackThumbUrl
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 6.dp, top = 6.dp)
                        .size(width = 24.dp, height = 18.dp)
                        .clip(RoundedCornerShape(SlateRadii.Badge))
                        .background(colors.badgeBg),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = number.toString(),
                        style = SlateTypography.EpisodeBadge,
                        color = Color.White,
                        maxLines = 1
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = title,
                    style = SlateTypography.VerticalEpisodeTitle,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        style = SlateTypography.VerticalEpisodeMeta,
                        color = colors.text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val barFraction = fraction?.takeIf { it > 0.01f }
                if (barFraction != null) {
                    SlateProgressBar(
                        progress = barFraction,
                        modifier = Modifier.width(160.dp),
                        trackColor = colors.surface2,
                        fillColor = colors.accent
                    )
                }
            }
            when {
                loading ->
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = colors.accent,
                        strokeWidth = 2.dp
                    )

                current ->
                    Icon(
                        imageVector = SlateIcons.PlayCircle,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(20.dp)
                    )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.line)
        )
    }
}
