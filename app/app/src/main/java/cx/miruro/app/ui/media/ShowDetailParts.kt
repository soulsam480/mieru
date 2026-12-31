package cx.miruro.app.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cx.miruro.app.data.oneshows.MediaDetail
import cx.miruro.app.data.oneshows.MediaEpisode
import cx.miruro.app.data.oneshows.SeasonInfo
import cx.miruro.app.ui.LocalSlateColors
import cx.miruro.app.ui.SlateTypography
import cx.miruro.app.ui.components.SlateChip
import cx.miruro.app.ui.components.SlateIcons
import cx.miruro.app.ui.detail.SlateEpisodeRow
import cx.miruro.app.ui.detail.progressPercent
import cx.miruro.app.ui.detail.runtimeHoursMinutes

/** 34dp season chips row with the selected season's episode count on the right. */
@Composable
internal fun ShowDetailSeasonRow(
    seasons: List<SeasonInfo>,
    selected: Int?,
    onSelect: (Int) -> Unit,
    episodeCount: Int
) {
    val colors = LocalSlateColors.current
    val listState = rememberLazyListState()
    val selectedIndex = seasons.indexOfFirst { it.number == selected }

    LaunchedEffect(selected, seasons.size) {
        if (selectedIndex >= 0) listState.animateScrollToItem(selectedIndex)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(seasons, key = { it.number }) { season ->
                val isSelected = season.number == selected
                SlateChip(
                    label = season.name.ifBlank { "Season ${season.number}" },
                    selected = isSelected,
                    onClick = { if (!isSelected) onSelect(season.number) }
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = "$episodeCount eps",
            style = SlateTypography.CountStrong,
            color = colors.text2,
            maxLines = 1
        )
    }
}

/** TV episode row: S{season} E{n} · {runtime}m · {pct}%. */
@Composable
internal fun ShowDetailEpisodeRow(
    episode: MediaEpisode,
    seasonNumber: Int,
    fraction: Float?,
    enabled: Boolean,
    loading: Boolean,
    current: Boolean,
    onPlay: () -> Unit,
    fallbackThumbUrl: String? = null
) {
    val runtime = episode.runtimeMinutes?.takeIf { it > 0 }
    val subtitle =
        buildString {
            append("S$seasonNumber E${episode.number}")
            runtime?.let { append(" · ${it}m") }
            progressPercent(fraction)?.let { append(" · $it%") }
        }
    SlateEpisodeRow(
        number = episode.number,
        title = episode.title.ifBlank { "Episode ${episode.number}" },
        subtitle = subtitle,
        thumbUrl = episode.stillUrl,
        fallbackThumbUrl = fallbackThumbUrl,
        fraction = fraction,
        clickable = enabled,
        dimmed = false,
        loading = loading,
        current = current,
        onClick = onPlay
    )
}

/** Calendar year, runtime and audio label separated by 1×26 hairlines. */
@Composable
internal fun ShowDetailMovieFacts(detail: MediaDetail, modifier: Modifier = Modifier) {
    val colors = LocalSlateColors.current
    val facts =
        buildList {
            detail.year?.let { add(MovieFact(SlateIcons.Calendar, it.toString())) }
            runtimeHoursMinutes(detail.runtimeMinutes)?.let {
                add(MovieFact(SlateIcons.Clock, it))
            }
            add(MovieFact(SlateIcons.Volume2, "Sub · Dub"))
        }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        facts.forEachIndexed { index, fact ->
            if (index > 0) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(26.dp)
                        .background(colors.line)
                )
            }
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = fact.icon,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = fact.value,
                    style = SlateTypography.SettingValue,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private data class MovieFact(val icon: ImageVector, val value: String)
