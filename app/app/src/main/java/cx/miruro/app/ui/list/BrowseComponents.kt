package cx.miruro.app.ui.list

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cx.miruro.app.data.ContinueItem
import cx.miruro.app.ui.Manrope
import cx.miruro.app.ui.SlateRadii
import cx.miruro.app.ui.SlateStrokes
import cx.miruro.app.ui.SlateTheme
import cx.miruro.app.ui.SlateTypography
import cx.miruro.app.ui.components.Artwork
import cx.miruro.app.ui.components.ContinueCard
import cx.miruro.app.ui.components.SlateCard
import cx.miruro.app.ui.components.SlateIconButton
import cx.miruro.app.ui.components.SlateIcons
import cx.miruro.app.ui.components.SlatePillButton

/** Genre labels offered by the browse Genres sheet, in design order. */
internal val GENRES_SHEET =
    listOf(
        "Action", "Adventure", "Comedy", "Drama", "Fantasy", "Mystery", "Romance",
        "Sci-Fi", "Slice of Life", "Sports"
    )

/** TV/Movies have no TMDB match for these two, so the sheet hides them there. */
internal val GENRES_SHEET_MEDIA =
    GENRES_SHEET.filterNot { it == "Slice of Life" || it == "Sports" }

/** Selected genres in sheet order joined for the grid header; null when no filter is active. */
internal fun genreFilterTitle(selected: Set<String>): String? =
    GENRES_SHEET.filter { it in selected }.joinToString(" · ").takeIf { it.isNotEmpty() }

/** 13/700 label for the selected sort tab and pill text actions. */
internal val BrowseActionStyle: TextStyle =
    TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Bold, fontSize = 13.sp)
private val SortTabInactiveStyle =
    TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Medium, fontSize = 13.sp)
private val SheetChipSelectedStyle =
    TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Bold, fontSize = 13.sp)
private val SheetChipUnselectedStyle =
    TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Medium, fontSize = 13.sp)
private val SheetClearStyle =
    TextStyle(fontFamily = Manrope, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
private val SheetPrimaryStyle =
    TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)

@Composable
internal fun BrowseAppBar(title: String, onOpenLibrary: () -> Unit, onOpenSettings: () -> Unit) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = SlateTypography.Wordmark,
            color = colors.text,
            maxLines = 1
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SlateIconButton(
                icon = SlateIcons.Bookmark,
                contentDescription = "Library",
                onClick = onOpenLibrary,
                tint = colors.text2
            )
            SlateIconButton(
                icon = SlateIcons.Settings,
                contentDescription = "Settings",
                onClick = onOpenSettings,
                tint = colors.text2
            )
        }
    }
}

/** Search field plus the Genres button on the browse screens; tapping the field opens Search. */
@Composable
internal fun BrowseSearchRow(
    placeholder: String,
    onSearchClick: () -> Unit,
    onGenresClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BrowseSearchPill(
            placeholder = placeholder,
            onClick = onSearchClick,
            modifier = Modifier.weight(1f)
        )
        GenresButton(onClick = onGenresClick)
    }
}

@Composable
private fun BrowseSearchPill(
    placeholder: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SlateTheme.colors
    val shape = RoundedCornerShape(SlateRadii.SearchField)
    Row(
        modifier = modifier
            .height(42.dp)
            .clip(shape)
            .background(colors.surface)
            .border(SlateStrokes.Default, colors.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = SlateIcons.Search,
            contentDescription = null,
            tint = colors.text2,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = placeholder,
            style = SlateTypography.SearchField,
            color = colors.text2,
            maxLines = 1
        )
    }
}

@Composable
private fun GenresButton(onClick: () -> Unit) {
    val colors = SlateTheme.colors
    val shape = RoundedCornerShape(SlateRadii.SearchField)
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(shape)
            .background(colors.surface)
            .border(SlateStrokes.Default, colors.line, shape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = SlateIcons.SlidersHorizontal,
            contentDescription = "Genres",
            tint = colors.accent,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
internal fun BrowseSortTabs(selected: String, onSelect: (String) -> Unit) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        SORTS.forEach { (value, label) ->
            val active = value == selected
            Column(
                modifier = Modifier
                    .height(28.dp)
                    .width(IntrinsicSize.Max)
                    .clickable(role = Role.Tab, onClick = { onSelect(value) }),
                verticalArrangement = Arrangement.Bottom,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = label,
                    style = if (active) BrowseActionStyle else SortTabInactiveStyle,
                    color = if (active) colors.text else colors.text2,
                    maxLines = 1
                )
                Spacer(Modifier.height(5.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(if (active) colors.accent else colors.bg)
                )
            }
        }
    }
}

@Composable
internal fun UpdateBanner(version: String, onClick: () -> Unit) {
    val colors = SlateTheme.colors
    SlateCard(
        modifier = Modifier.fillMaxWidth(),
        radius = SlateRadii.Input,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Version $version is available",
                style = SlateTypography.Info,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = "Install",
                style = BrowseActionStyle,
                color = colors.accentText,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun InlineRetryRow(message: String, onRetry: () -> Unit) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onRetry)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = message,
            style = SlateTypography.Info,
            color = MaterialTheme.colorScheme.error,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = "Retry",
            style = BrowseActionStyle,
            color = colors.accentText,
            maxLines = 1
        )
    }
}

@Composable
internal fun BrowseLoadingBar() {
    val colors = SlateTheme.colors
    LinearProgressIndicator(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp),
        color = colors.accent,
        trackColor = colors.track
    )
}

@Composable
internal fun CenteredBlock(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
internal fun SlateLoading(modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = SlateTheme.colors.accent)
    }
}

@Composable
internal fun SlateErrorState(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val colors = SlateTheme.colors
    Column(
        modifier = modifier.padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(text = "Could not load", style = SlateTypography.SectionHead, color = colors.text)
        if (message.isNotBlank()) {
            Text(
                text = message,
                style = SlateTypography.DetailMeta,
                color = colors.text2,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(Modifier.padding(top = 4.dp).width(180.dp)) {
            SlatePillButton(label = "Retry", onClick = onRetry)
        }
    }
}

@Composable
internal fun EmptyState(message: String, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            text = message,
            style = SlateTypography.ResultTitle,
            color = SlateTheme.colors.text2
        )
    }
}

@Composable
internal fun BrowseSectionHeader(icon: ImageVector, title: String) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = title,
            style = SlateTypography.SectionHead,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
internal fun ContinueSection(items: List<ContinueItem>, onResume: (ContinueItem) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BrowseSectionHeader(icon = SlateIcons.History, title = "Continue watching")
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(items, key = { "${it.kind}:${it.animeId}" }) { item ->
                ContinueCard(
                    title = item.title,
                    subtitle = continueSubtitle(item),
                    imageUrl = item.cover,
                    progress = item.watchedFraction(),
                    onClick = { onResume(item) }
                )
            }
        }
    }
}

/** Grid poster tile: fills its cell width, 2:3 artwork, one-line title and optional meta. */
@Composable
internal fun BrowsePosterCard(
    title: String,
    posterUrl: String?,
    meta: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SlateTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Artwork(
            model = posterUrl,
            contentDescription = title,
            title = title,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
            shape = RoundedCornerShape(SlateRadii.PosterCard)
        )
        Text(
            text = title,
            style = SlateTypography.PosterTitle,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (meta != null) {
            Text(
                text = meta,
                style = SlateTypography.PostMeta,
                color = colors.text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

internal fun ContinueItem.watchedFraction(): Float =
    if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

internal fun continueSubtitle(item: ContinueItem): String {
    val remaining = remainingText(item)
    return if (remaining != null) "${episodeLabel(item)} · $remaining" else episodeLabel(item)
}

internal fun episodeLabel(item: ContinueItem): String = when {
    item.kind == "MOVIE" -> "Movie"
    item.season > 0 -> "S${item.season} E${item.episode}"
    else -> "EP ${item.episode}"
}

internal fun remainingText(item: ContinueItem): String? {
    if (item.durationMs <= 0L) return null
    val remainingMs = item.durationMs - item.positionMs
    if (remainingMs <= 0L) return null
    val totalMinutes = ((remainingMs + 59_999L) / 60_000L).toInt()
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 && minutes > 0 -> "$hours h $minutes min left"
        hours > 0 -> "$hours h left"
        else -> "$minutes min left"
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun GenresSheet(
    selected: Set<String>,
    onDismiss: () -> Unit,
    onApply: (Set<String>) -> Unit,
    genres: List<String> = GENRES_SHEET
) {
    val colors = SlateTheme.colors
    val dark = SlateTheme.isDark
    var draft by remember { mutableStateOf(selected) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = SlateRadii.Sheet, topEnd = SlateRadii.Sheet),
        containerColor = colors.surface,
        contentColor = colors.text,
        scrimColor = Color.Black.copy(alpha = 0.55f),
        dragHandle = null
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = SlateIcons.SlidersHorizontal,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Genres",
                        style = SlateTypography.SheetTitle,
                        color = colors.text,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(role = Role.Button, onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = SlateIcons.X,
                        contentDescription = "Close",
                        tint = colors.text2,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 18.dp, top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SheetGenreChip(
                    label = "All",
                    selected = draft.isEmpty(),
                    onClick = { draft = emptySet() }
                )
                genres.forEach { genre ->
                    SheetGenreChip(
                        label = genre,
                        selected = genre in draft,
                        onClick = {
                            draft = if (genre in draft) draft - genre else draft + genre
                        }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(70.dp)
                    .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .height(44.dp)
                        .clip(RoundedCornerShape(SlateRadii.ShowResults))
                        .clickable(role = Role.Button, onClick = { draft = emptySet() })
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Clear",
                        style = SheetClearStyle,
                        color = colors.text2,
                        maxLines = 1
                    )
                }
                val buttonContent = if (dark) Color.Black else Color.White
                Row(
                    modifier = Modifier
                        .height(44.dp)
                        .clip(RoundedCornerShape(SlateRadii.ShowResults))
                        .background(colors.accent)
                        .clickable(role = Role.Button, onClick = { onApply(draft) })
                        .padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = SlateIcons.Check,
                        contentDescription = null,
                        tint = buttonContent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Show results",
                        style = SheetPrimaryStyle,
                        color = buttonContent,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetGenreChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = SlateTheme.colors
    val shape = RoundedCornerShape(SlateRadii.GenresPill)
    val background =
        if (selected) {
            colors.accentSoft
        } else if (SlateTheme.isDark) {
            colors.surface2
        } else {
            colors.bg
        }
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(shape)
            .background(background)
            .border(
                SlateStrokes.Default,
                if (selected) colors.accent else colors.line,
                shape
            )
            .toggleable(
                value = selected,
                role = Role.Checkbox,
                onValueChange = { onClick() }
            )
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = if (selected) SheetChipSelectedStyle else SheetChipUnselectedStyle,
            color = if (selected) colors.accentText else colors.text2,
            maxLines = 1
        )
    }
}
