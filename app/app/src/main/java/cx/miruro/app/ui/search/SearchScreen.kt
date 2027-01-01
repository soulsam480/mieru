package cx.miruro.app.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cx.miruro.app.data.Anime
import cx.miruro.app.data.MiruroApi
import cx.miruro.app.data.oneshows.MediaCard
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.OneShowsApi
import cx.miruro.app.ui.Manrope
import cx.miruro.app.ui.SlateRadii
import cx.miruro.app.ui.SlateTheme
import cx.miruro.app.ui.SlateTypography
import cx.miruro.app.ui.components.Artwork
import cx.miruro.app.ui.components.SlateFilterChip
import cx.miruro.app.ui.components.SlateIcons
import cx.miruro.app.ui.components.SlateSearchField
import cx.miruro.app.ui.list.BrowseAppBar
import cx.miruro.app.ui.list.EmptyState
import cx.miruro.app.ui.list.SlateErrorState
import cx.miruro.app.ui.list.SlateLoading
import cx.miruro.app.ui.list.animeSearchMeta
import cx.miruro.app.ui.media.cardSpotlightMeta

private val ResultTitleLightStyle =
    TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Bold, fontSize = 14.sp)

@Composable
fun SearchScreen(
    api: MiruroApi,
    oneShows: OneShowsApi,
    onBack: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAnime: (Anime) -> Unit,
    onOpenMedia: (MediaCard) -> Unit
) {
    val vm: SearchViewModel = viewModel { SearchViewModel(api, oneShows) }
    val state by vm.state.collectAsStateWithLifecycle()
    val colors = SlateTheme.colors
    val dark = SlateTheme.isDark
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboard?.show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        BrowseAppBar(
            title = "Mieru",
            onOpenLibrary = onOpenLibrary,
            onOpenSettings = onOpenSettings,
            onBack = {
                keyboard?.hide()
                onBack()
            }
        )

        SlateSearchField(
            value = state.query,
            onValueChange = vm::onQueryChange,
            modifier = Modifier.padding(horizontal = 16.dp),
            placeholder = "Search anime, TV and movies",
            focusRequester = focusRequester,
            onSearch = { keyboard?.hide() },
            trailing =
                if (state.query.isEmpty()) {
                    null
                } else {
                    {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(
                                    role = Role.Button,
                                    onClick = { vm.onQueryChange("") }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = SlateIcons.X,
                                contentDescription = "Clear",
                                tint = if (dark) colors.text3 else colors.text2,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SearchFilter.entries.forEach { filter ->
                SlateFilterChip(
                    label = filter.name,
                    selected = state.filter == filter,
                    onClick = { vm.onFilterChange(filter) }
                )
            }
        }

        val results =
            when (state.filter) {
                SearchFilter.All ->
                    state.anime.map(SearchResult::AnimeResult) +
                        state.media.map(SearchResult::MediaResult)

                SearchFilter.Anime -> state.anime.map(SearchResult::AnimeResult)

                SearchFilter.TV ->
                    state.media
                        .filter { it.kind == MediaKind.TV }
                        .map(SearchResult::MediaResult)

                SearchFilter.Movies ->
                    state.media
                        .filter { it.kind == MediaKind.MOVIE }
                        .map(SearchResult::MediaResult)
            }

        when {
            state.query.isBlank() -> Unit

            state.loading ->
                SlateLoading(Modifier.fillMaxWidth().weight(1f))

            state.error != null ->
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    SlateErrorState(message = state.error.orEmpty(), onRetry = vm::retry)
                }

            results.isEmpty() ->
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    EmptyState("Nothing found")
                }

            else ->
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item(key = "count") {
                        ResultsCount(
                            text = "${results.size} results for ${state.query.trim()}",
                            dark = dark
                        )
                    }
                    items(results, key = { it.key }) { result ->
                        when (result) {
                            is SearchResult.AnimeResult ->
                                SearchResultRow(
                                    title = result.anime.title.best(),
                                    meta = animeSearchMeta(result.anime, includeCounts = dark),
                                    imageUrl = result.anime.coverUrl,
                                    dark = dark,
                                    onClick = { onOpenAnime(result.anime) }
                                )

                            is SearchResult.MediaResult ->
                                SearchResultRow(
                                    title = result.card.title,
                                    meta = cardSpotlightMeta(result.card),
                                    imageUrl = result.card.posterUrl,
                                    dark = dark,
                                    onClick = { onOpenMedia(result.card) }
                                )
                        }
                    }
                }
        }
    }
}

@Composable
private fun ResultsCount(text: String, dark: Boolean) {
    val colors = SlateTheme.colors
    if (dark) {
        Text(
            text = text,
            style = SlateTypography.SearchCount,
            color = colors.text3,
            maxLines = 1
        )
    } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = SlateIcons.Search,
                contentDescription = null,
                tint = colors.text2,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = text,
                style = SlateTypography.SearchCount,
                color = colors.text2,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SearchResultRow(
    title: String,
    meta: String,
    imageUrl: String?,
    dark: Boolean,
    onClick: () -> Unit
) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(84.dp)
            .clickable(role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Artwork(
            model = imageUrl,
            contentDescription = title,
            title = title,
            modifier = Modifier.size(width = 56.dp, height = 84.dp),
            shape = RoundedCornerShape(SlateRadii.MiniPoster)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                style = if (dark) SlateTypography.ResultTitle else ResultTitleLightStyle,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = meta,
                style =
                    if (dark) {
                        SlateTypography.SubtitleAction
                    } else {
                        SlateTypography.VerticalEpisodeMeta
                    },
                color = colors.text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = if (dark) SlateIcons.ChevronRight else SlateIcons.PlayCircle,
            contentDescription = null,
            tint = if (dark) colors.text3 else colors.accent,
            modifier = Modifier.size(if (dark) 16.dp else 20.dp)
        )
    }
}
