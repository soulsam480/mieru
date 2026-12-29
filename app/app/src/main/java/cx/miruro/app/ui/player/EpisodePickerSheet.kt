package cx.miruro.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import cx.miruro.app.data.oneshows.SeasonInfo

@Composable
internal fun EpisodePickerContent(
    state: EpisodePickerState,
    onSelectSeason: (Int) -> Unit,
    onRetry: () -> Unit,
    onSelectEpisode: (season: Int, episode: Int) -> Unit
) {
    when (state) {
        EpisodePickerState.Hidden -> Unit
        is EpisodePickerState.Tv -> TvPickerContent(state, onSelectSeason, onRetry, onSelectEpisode)
        is EpisodePickerState.Anime -> AnimePickerContent(state, onRetry, onSelectEpisode)
    }
}

@Composable
private fun TvPickerContent(
    state: EpisodePickerState.Tv,
    onSelectSeason: (Int) -> Unit,
    onRetry: () -> Unit,
    onSelectEpisode: (season: Int, episode: Int) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = MAX_PICKER_SHEET_HEIGHT),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        item { PickerTitle("Episodes") }
        if (state.seasons.isNotEmpty()) {
            item {
                SeasonChips(
                    seasons = state.seasons,
                    selectedSeason = state.selectedSeason,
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
        }
        val rowsVisible =
            state.items.isNotEmpty() &&
                !state.episodesLoading &&
                state.episodesError == null
        if (rowsVisible) {
            items(state.items, key = { it.number }) { item ->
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
    onSelectEpisode: (season: Int, episode: Int) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = MAX_PICKER_SHEET_HEIGHT),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        item { PickerTitle("Episodes") }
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
private fun PickerTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp)
    )
}

@Composable
private fun SeasonChips(seasons: List<SeasonInfo>, selectedSeason: Int?, onSelect: (Int) -> Unit) {
    LazyRow(
        modifier = Modifier.padding(bottom = 8.dp),
        contentPadding = PaddingValues(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(seasons, key = { it.number }) { season ->
            val selected = season.number == selectedSeason
            Row(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .clip(PlayerTokens.PillShape)
                    .background(
                        if (selected) {
                            PlayerTokens.SheetSelected
                        } else {
                            Color.White.copy(alpha = 0.06f)
                        }
                    )
                    .selectable(selected = selected, role = Role.Tab) {
                        if (!selected) onSelect(season.number)
                    }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (selected) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    season.name.ifBlank { "Season ${season.number}" },
                    color =
                        if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (current) PlayerTokens.SheetSelected else Color.Transparent)
            .selectable(
                selected = current,
                enabled = released,
                role = Role.Button,
                onClick = onClick
            )
            .alpha(if (released) 1f else 0.45f)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(96.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (!thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    number.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                color =
                    if (current) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (supporting.isNotBlank()) {
                Text(
                    supporting,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (progressFraction != null && progressFraction > 0.01f) {
                Spacer(Modifier.height(5.dp))
                LinearProgressIndicator(
                    progress = { progressFraction.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }

        Spacer(Modifier.width(8.dp))

        Icon(
            when {
                !released -> Icons.Filled.Lock
                current -> Icons.Filled.Check
                else -> Icons.Filled.PlayArrow
            },
            contentDescription =
                when {
                    !released -> "Locked"
                    current -> "Now playing"
                    else -> null
                },
            tint =
                if (current) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            modifier = Modifier.size(20.dp)
        )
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
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 2.dp,
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
private fun PickerError(message: String, onRetry: () -> Unit) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text(
            "Could not load episodes",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (message.isNotBlank()) {
            Text(
                message,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 44.dp)) {
            Text("Retry")
        }
    }
}

@Composable
private fun PickerMessage(message: String) {
    Text(
        message,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
    )
}

private val MAX_PICKER_SHEET_HEIGHT = 520.dp
