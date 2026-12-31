package cx.miruro.app.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cx.miruro.app.data.ContinueItem
import cx.miruro.app.data.ProgressStore
import cx.miruro.app.data.WatchlistItem
import cx.miruro.app.data.WatchlistStore
import cx.miruro.app.ui.LocalSlateColors
import cx.miruro.app.ui.SlateRadii
import cx.miruro.app.ui.SlateTypography
import cx.miruro.app.ui.components.Artwork
import cx.miruro.app.ui.components.SlateCard
import cx.miruro.app.ui.components.SlateIconButton
import cx.miruro.app.ui.components.SlateIcons
import cx.miruro.app.ui.components.SlateProgressBar
import cx.miruro.app.ui.components.SlateSectionHead
import cx.miruro.app.ui.list.episodeLabel
import cx.miruro.app.ui.list.remainingText
import cx.miruro.app.ui.list.watchedFraction
import kotlin.math.roundToInt

private const val ANIME = "ANIME"

@Composable
fun LibraryScreen(
    progress: ProgressStore,
    watchlist: WatchlistStore,
    onBack: () -> Unit,
    onOpenAnime: (id: String, title: String) -> Unit,
    onOpenMedia: (kind: String, id: String, title: String) -> Unit,
    onOpenSettings: () -> Unit
) {
    val colors = LocalSlateColors.current
    val progressRevision by progress.revision.collectAsStateWithLifecycle()
    val watchlistRevision by watchlist.revision.collectAsStateWithLifecycle()
    val continueItems = remember(progressRevision) { progress.continueWatchingAll() }
    val saved = remember(watchlistRevision) { watchlist.items() }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(colors.bg)
                .statusBarsPadding()
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SlateIconButton(
                icon = SlateIcons.ArrowLeft,
                contentDescription = "Back",
                onClick = onBack
            )
            Text(
                "Library",
                style = SlateTypography.LibraryHeader,
                color = colors.text,
                maxLines = 1
            )
            Spacer(Modifier.weight(1f))
            SlateIconButton(
                icon = SlateIcons.Settings,
                contentDescription = "Settings",
                onClick = onOpenSettings,
                tint = colors.text2
            )
        }

        if (continueItems.isEmpty() && saved.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Nothing here yet. Save something with the bookmark, or start watching.",
                    style = SlateTypography.MovieSynopsis,
                    color = colors.text2
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 2.dp,
                    bottom = 32.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (continueItems.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SlateSectionHead(
                                title = "Continue watching",
                                icon = SlateIcons.History,
                                emphasized = true
                            )
                            continueItems.forEach { entry ->
                                ContinueCard(entry) {
                                    open(
                                        entry.kind,
                                        entry.animeId,
                                        entry.title,
                                        onOpenAnime,
                                        onOpenMedia
                                    )
                                }
                            }
                        }
                    }
                }

                if (saved.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = SlateIcons.Bookmark,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                "Watchlist",
                                style = SlateTypography.SectionHeadLibrary,
                                color = colors.text,
                                maxLines = 1
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                "${saved.size}",
                                style = SlateTypography.CountStrong,
                                color = colors.text2
                            )
                        }
                    }

                    items(saved, key = { "${it.kind}-${it.id}" }) { entry ->
                        WatchlistCard(
                            item = entry,
                            onClick = {
                                open(entry.kind, entry.id, entry.title, onOpenAnime, onOpenMedia)
                            },
                            onRemove = { watchlist.toggle(entry) }
                        )
                    }
                }
            }
        }
    }
}

private fun open(
    kind: String,
    id: String,
    title: String,
    onOpenAnime: (String, String) -> Unit,
    onOpenMedia: (String, String, String) -> Unit
) {
    if (kind == ANIME) onOpenAnime(id, title) else onOpenMedia(kind, id, title)
}

@Composable
private fun ContinueCard(item: ContinueItem, onClick: () -> Unit) {
    val colors = LocalSlateColors.current
    val fraction = item.watchedFraction()
    val percent = (fraction * 100f).roundToInt()
    val label = episodeLabel(item)
    val remaining = remainingText(item)

    SlateCard(radius = SlateRadii.LibraryContinue, onClick = onClick) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Artwork(
                model = item.cover,
                contentDescription = item.title,
                title = item.title,
                modifier = Modifier.size(width = 112.dp, height = 63.dp),
                shape = RoundedCornerShape(10.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    item.title,
                    style = SlateTypography.VerticalEpisodeTitle,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    label,
                    style = SlateTypography.VerticalEpisodeMeta,
                    color = colors.text2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                SlateProgressBar(
                    progress = fraction,
                    modifier = Modifier.width(200.dp),
                    trackColor = colors.surface2,
                    fillColor = colors.accent
                )
                Text(
                    text = if (remaining != null) "$percent% · $remaining" else "$percent%",
                    style = SlateTypography.PostMeta,
                    color = colors.text2,
                    maxLines = 1
                )
            }
            Icon(
                imageVector = SlateIcons.PlayCircle,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun WatchlistCard(item: WatchlistItem, onClick: () -> Unit, onRemove: () -> Unit) {
    val colors = LocalSlateColors.current
    Column(Modifier.clickable(onClick = onClick)) {
        Box {
            Artwork(
                model = item.poster,
                contentDescription = item.title,
                title = item.title,
                modifier = Modifier.size(width = 118.dp, height = 177.dp),
                shape = RoundedCornerShape(SlateRadii.PosterCard)
            )
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(colors.accentSoft)
                        .clickable(role = Role.Button, onClick = onRemove),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = SlateIcons.Bookmark,
                    contentDescription = "Remove from watchlist",
                    tint = colors.accent,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            item.title,
            style = SlateTypography.PosterTitleLibrary,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            kindLabel(item.kind),
            style = SlateTypography.PostMeta,
            color = colors.text2,
            maxLines = 1
        )
    }
}

private fun kindLabel(kind: String): String = when (kind.uppercase()) {
    "MOVIE" -> "Movie"
    "TV" -> "TV"
    else -> "Anime"
}
