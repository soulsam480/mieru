package cx.miruro.app.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cx.miruro.app.data.Anime
import cx.miruro.app.ui.LocalSlateColors
import cx.miruro.app.ui.SlateTypography
import cx.miruro.app.ui.components.SlateChip

@Composable
internal fun SeasonRow(
    seasons: List<Anime>,
    currentId: String,
    onSelectSeason: (String) -> Unit,
    episodeCount: Int? = null
) {
    val colors = LocalSlateColors.current
    val listState = rememberLazyListState()
    val selectedIndex = seasons.indexOfFirst { it.id == currentId }

    // The row starts at season 1, so the active chip is often off-screen. Bring it into view.
    LaunchedEffect(currentId, seasons.size) {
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
            items(seasons, key = { it.id }) { season ->
                val isCurrent = season.id == currentId
                SlateChip(
                    label = seasonLabel(season, seasons),
                    selected = isCurrent,
                    onClick = { if (!isCurrent) onSelectSeason(season.id) }
                )
            }
        }
        if (episodeCount != null) {
            Spacer(Modifier.width(10.dp))
            Text(
                text = "$episodeCount eps",
                style = SlateTypography.CountStrong,
                color = colors.text2,
                maxLines = 1
            )
        }
    }
}

/** The season's own name when the API has one, else the franchise prefix trimmed from the title. */
internal fun seasonLabel(season: Anime, all: List<Anime>): String {
    season.airedSeason?.name?.takeIf { it.isNotBlank() }?.let { return it }
    season.airedSeason?.number?.let { return "Season $it" }

    val titles = all.map { it.title.best() }
    val shared = titles.reduceOrNull { a, b -> a.commonPrefixWith(b) }.orEmpty()
    val trimmed = season.title.best().removePrefix(shared).trim(' ', '-', ':')

    return trimmed.ifBlank { "Season ${all.indexOfFirst { it.id == season.id } + 1}" }
}
