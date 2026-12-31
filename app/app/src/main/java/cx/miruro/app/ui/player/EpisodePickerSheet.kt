package cx.miruro.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cx.miruro.app.data.oneshows.SeasonInfo
import cx.miruro.app.ui.LocalSlateColors
import cx.miruro.app.ui.SlateRadii
import cx.miruro.app.ui.SlateStrokes
import cx.miruro.app.ui.SlateTypography
import cx.miruro.app.ui.components.Artwork
import cx.miruro.app.ui.components.SlateIcons
import cx.miruro.app.ui.components.SlateProgressBar

@Composable
internal fun EpisodePickerContent(
    state: EpisodePickerState,
    onSelectSeason: (Int) -> Unit,
    onRetry: () -> Unit,
    onSelectEpisode: (season: Int, episode: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    when (state) {
        EpisodePickerState.Hidden -> Unit

        is EpisodePickerState.Tv ->
            TvPickerContent(state, onSelectSeason, onRetry, onSelectEpisode, modifier)

        is EpisodePickerState.Anime -> AnimePickerContent(state, onRetry, onSelectEpisode, modifier)
    }
}

@Composable
private fun TvPickerContent(
    state: EpisodePickerState.Tv,
    onSelectSeason: (Int) -> Unit,
    onRetry: () -> Unit,
    onSelectEpisode: (season: Int, episode: Int) -> Unit,
    modifier: Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        if (state.seasons.isNotEmpty()) {
            item {
                SeasonChipsRow(
                    seasons = state.seasons,
                    selectedSeason = state.selectedSeason,
                    episodeCount = state.items.size,
                    onSelect = onSelectSeason
                )
            }
        }
        when {
            state.seasonsLoading && state.seasons.isEmpty() -> item { PickerLoading() }

            state.seasonsError != null && state.seasons.isEmpty() -> item {
                PickerError(
                    message = state.episodesError ?: state.seasonsError,
                    onRetry = onRetry
                )
            }

            state.episodesError != null -> item {
                PickerError(message = state.episodesError, onRetry = onRetry)
            }

            state.episodesLoading -> item { PickerLoading() }

            state.items.isEmpty() -> item {
                PickerMessage("No episodes listed for this season.")
            }

            else -> items(state.items, key = { it.number }) { item ->
                val season = state.selectedSeason ?: return@items
                EpisodePickerRow(
                    thumbnailUrl = item.thumbnailUrl,
                    number = item.number,
                    title = item.title,
                    supporting = item.supporting,
                    progressFraction = item.progressFraction,
                    current = item.current,
                    released = true,
                    onClick = { onSelectEpisode(season, item.number) }
                )
            }
        }
    }
}

@Composable
private fun AnimePickerContent(
    state: EpisodePickerState.Anime,
    onRetry: () -> Unit,
    onSelectEpisode: (season: Int, episode: Int) -> Unit,
    modifier: Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        when {
            state.loading -> item { PickerLoading() }

            state.error != null -> item { PickerError(state.error, onRetry) }

            state.items.isEmpty() -> item {
                PickerMessage("No episodes available for this show.")
            }

            else -> items(state.items, key = { it.number }) { item ->
                EpisodePickerRow(
                    thumbnailUrl = item.thumbnailUrl,
                    number = item.number,
                    title = item.title,
                    supporting = item.supporting,
                    progressFraction = item.progressFraction,
                    current = item.current,
                    released = item.released,
                    onClick = { onSelectEpisode(0, item.number) }
                )
            }
        }
    }
}

@Composable
private fun SeasonChipsRow(
    seasons: List<SeasonInfo>,
    selectedSeason: Int?,
    episodeCount: Int,
    onSelect: (Int) -> Unit
) {
    val colors = LocalSlateColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 8.dp)
            .height(34.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LazyRow(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 18.dp, end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(seasons, key = { it.number }) { season ->
                SeasonChip(
                    season = season,
                    selected = season.number == selectedSeason,
                    onClick = { onSelect(season.number) }
                )
            }
        }
        if (episodeCount > 0) {
            Text(
                "$episodeCount eps",
                style = SlateTypography.Count,
                color = colors.text2,
                maxLines = 1,
                modifier = Modifier.padding(start = 4.dp, end = 18.dp)
            )
        }
    }
}

@Composable
private fun SeasonChip(season: SeasonInfo, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalSlateColors.current
    val shape = RoundedCornerShape(SlateRadii.SeasonChip)
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(shape)
            .background(if (selected) colors.accentSoft else colors.surface2)
            .then(
                if (selected) {
                    Modifier
                } else {
                    Modifier.border(SlateStrokes.Default, colors.line, shape)
                }
            )
            .selectable(selected = selected, role = Role.Tab) {
                if (!selected) onClick()
            }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            season.name.ifBlank { "Season ${season.number}" },
            color = if (selected) colors.accentText else colors.text2,
            style =
                if (selected) {
                    PlayerType.SeasonChipActive
                } else {
                    PlayerType.SeasonChipInactive
                },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EpisodePickerRow(
    thumbnailUrl: String?,
    number: Int,
    title: String,
    supporting: String,
    progressFraction: Float?,
    current: Boolean,
    released: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalSlateColors.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (released) 1f else 0.45f)
                .selectable(
                    selected = current,
                    enabled = released,
                    role = Role.Button,
                    onClick = onClick
                )
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                number.toString(),
                style = PlayerType.EpisodeNumber,
                color = if (current) colors.accent else colors.text3,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.width(16.dp)
            )
            Artwork(
                model = thumbnailUrl,
                contentDescription = null,
                title = number.toString(),
                modifier = Modifier.size(72.dp, 40.dp),
                shape = RoundedCornerShape(SlateRadii.SheetThumb),
                sheetThumb = true,
                showBlackCircle = false
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    title,
                    style = PlayerType.EpisodeTitle,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (supporting.isNotBlank()) {
                    Text(
                        supporting,
                        style = SlateTypography.SubtitleAction,
                        color = colors.text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (progressFraction != null && progressFraction > 0.01f) {
                    SlateProgressBar(
                        progress = progressFraction,
                        modifier = Modifier.widthIn(max = 150.dp).fillMaxWidth(),
                        trackColor = colors.line,
                        fillColor = colors.accent
                    )
                }
            }
            if (current) {
                Icon(
                    SlateIcons.PlayCircle,
                    contentDescription = "Now playing",
                    tint = colors.accent,
                    modifier = Modifier.size(18.dp)
                )
            } else if (!released) {
                Icon(
                    SlateIcons.Lock,
                    contentDescription = "Locked",
                    tint = colors.text3,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
    }
}

@Composable
private fun PickerLoading() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(
            color = LocalSlateColors.current.accent,
            strokeWidth = 2.dp,
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
private fun PickerError(message: String, onRetry: () -> Unit) {
    val colors = LocalSlateColors.current
    Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
        Text(
            "Could not load episodes",
            style = SlateTypography.SheetRowTitle,
            color = colors.text
        )
        if (message.isNotBlank()) {
            Text(
                message,
                style = SlateTypography.SubtitleAction,
                color = colors.text2,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        PlayerFlatButton(
            label = "Retry",
            onClick = onRetry,
            color = colors.accent
        )
    }
}

@Composable
private fun PickerMessage(message: String) {
    Text(
        message,
        style = SlateTypography.SubtitleAction,
        color = LocalSlateColors.current.text2,
        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
    )
}
