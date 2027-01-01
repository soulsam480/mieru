package cx.miruro.app.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cx.miruro.app.data.ContinueItem
import cx.miruro.app.data.ProgressStore
import cx.miruro.app.data.oneshows.MediaCard
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.MediaSort
import cx.miruro.app.data.oneshows.OneShowsApi
import cx.miruro.app.ui.SlateTheme
import cx.miruro.app.ui.components.SlateIcons
import cx.miruro.app.ui.list.BrowseAppBar
import cx.miruro.app.ui.list.BrowseLoadingBar
import cx.miruro.app.ui.list.BrowsePosterCard
import cx.miruro.app.ui.list.BrowseSearchRow
import cx.miruro.app.ui.list.BrowseSectionHeader
import cx.miruro.app.ui.list.BrowseSortTabs
import cx.miruro.app.ui.list.CenteredBlock
import cx.miruro.app.ui.list.ContinueSection
import cx.miruro.app.ui.list.EmptyState
import cx.miruro.app.ui.list.GENRES_SHEET_MEDIA
import cx.miruro.app.ui.list.GenresSheet
import cx.miruro.app.ui.list.InlineRetryRow
import cx.miruro.app.ui.list.SlateErrorState
import cx.miruro.app.ui.list.SlateLoading
import cx.miruro.app.ui.list.genreFilterTitle

@Composable
fun ShowsScreen(
    api: OneShowsApi,
    kind: MediaKind,
    progress: ProgressStore,
    onResume: (ContinueItem) -> Unit,
    onOpen: (MediaCard) -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit
) {
    val vm: ShowsViewModel =
        viewModel(key = "shows-${kind.name}") { ShowsViewModel(api, kind, progress) }
    val state by vm.state.collectAsStateWithLifecycle()
    val gridState = rememberLazyGridState()

    // Recomputed whenever anything is watched and again on resume, so coming back from the
    // player always shows fresh Continue watching items.
    val progressRevision by progress.revision.collectAsStateWithLifecycle()
    var resumeRefresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumeRefresh++ }
    val continueItems = remember(progressRevision, resumeRefresh, kind) {
        progress.continueWatching(kind.name)
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val info = gridState.layoutInfo
            val last =
                info.visibleItemsInfo.lastOrNull()?.index
                    ?: return@derivedStateOf false
            val total = info.totalItemsCount
            total > 0 && last >= total - 4
        }
    }
    LaunchedEffect(shouldLoadMore, state.error, state.loadingMore, state.loading) {
        // A failed page waits for the Retry row instead of re-firing on every recomposition.
        if (shouldLoadMore && state.hasMore && state.error == null &&
            !state.loadingMore && !state.loading
        ) {
            vm.loadMore()
        }
    }

    // Saved, so returning from a title does not look like a key change and jump the grid to top.
    val feedKey = "${state.sort}|${state.genres.sorted().joinToString(",")}"
    var feedKeys by rememberSaveable { mutableStateOf(feedKey) }
    LaunchedEffect(feedKey) {
        if (feedKey != feedKeys) {
            feedKeys = feedKey
            gridState.scrollToItem(0)
        }
    }

    var genresOpen by rememberSaveable { mutableStateOf(false) }
    val colors = SlateTheme.colors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
    ) {
        BrowseAppBar(
            title = browseTitle(kind),
            onOpenLibrary = onOpenLibrary,
            onOpenSettings = onOpenSettings
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize(),
            state = gridState,
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 10.dp,
                bottom = 24.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                BrowseSearchRow(
                    placeholder = browseSearchPlaceholder(kind),
                    onSearchClick = onOpenSearch,
                    onGenresClick = { genresOpen = true }
                )
            }
            item(key = "sort-tabs", span = { GridItemSpan(maxLineSpan) }) {
                BrowseSortTabs(
                    selected = state.sort,
                    onSelect = vm::onSortChange,
                    tabs = MediaSort.tabs(state.forYouAvailable)
                )
            }
            state.error?.takeIf { state.items.isNotEmpty() }?.let { message ->
                item(key = "inline-error", span = { GridItemSpan(maxLineSpan) }) {
                    InlineRetryRow(message = message, onRetry = vm::retry)
                }
            }
            if (state.loading && state.items.isNotEmpty()) {
                item(key = "loading-bar", span = { GridItemSpan(maxLineSpan) }) {
                    BrowseLoadingBar()
                }
            }
            when {
                state.loading && state.items.isEmpty() ->
                    item(key = "state-loading", span = { GridItemSpan(maxLineSpan) }) {
                        CenteredBlock { SlateLoading() }
                    }

                state.error != null && state.items.isEmpty() ->
                    item(key = "state-error", span = { GridItemSpan(maxLineSpan) }) {
                        CenteredBlock {
                            SlateErrorState(message = state.error.orEmpty(), onRetry = vm::retry)
                        }
                    }

                else -> {
                    val contentAlpha =
                        if (state.loading && state.items.isNotEmpty()) 0.45f else 1f
                    if (continueItems.isNotEmpty()) {
                        item(key = "continue", span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.alpha(contentAlpha)) {
                                ContinueSection(items = continueItems, onResume = onResume)
                            }
                        }
                    }
                    if (state.items.isNotEmpty()) {
                        val genreTitle = genreFilterTitle(state.genres)
                        if (genreTitle != null) {
                            item(key = "section-header", span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.alpha(contentAlpha)) {
                                    BrowseSectionHeader(
                                        icon = SlateIcons.SlidersHorizontal,
                                        title = genreTitle
                                    )
                                }
                            }
                        }
                        items(state.items, key = { "${it.kind}-${it.id}" }) { card ->
                            BrowsePosterCard(
                                title = card.title,
                                posterUrl = card.posterUrl,
                                meta = cardMeta(card).ifEmpty { null },
                                onClick = { onOpen(card) },
                                modifier = Modifier.alpha(contentAlpha)
                            )
                        }
                    }
                    if (state.loadingMore) {
                        item(key = "loading-more", span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    color = colors.accent,
                                    strokeWidth = 2.dp
                                )
                            }
                        }
                    }
                    if (state.items.isEmpty() && !state.loading && !state.loadingMore &&
                        continueItems.isEmpty()
                    ) {
                        item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                            CenteredBlock { EmptyState("Nothing found") }
                        }
                    }
                }
            }
        }
    }

    if (genresOpen) {
        GenresSheet(
            selected = state.genres,
            onDismiss = { genresOpen = false },
            onApply = { selected ->
                genresOpen = false
                vm.onGenresChange(selected)
            },
            genres = GENRES_SHEET_MEDIA
        )
    }
}
