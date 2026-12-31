package cx.miruro.app.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cx.miruro.app.data.FranchiseStore
import cx.miruro.app.data.MiruroApi
import cx.miruro.app.data.ProgressStore
import cx.miruro.app.data.WatchlistItem
import cx.miruro.app.data.WatchlistStore
import cx.miruro.app.ui.LocalSlateColors
import cx.miruro.app.ui.SlateTypography
import cx.miruro.app.ui.components.shareText
import cx.miruro.app.ui.list.animeScoreText

@Composable
fun DetailScreen(
    api: MiruroApi,
    progress: ProgressStore,
    franchises: FranchiseStore,
    watchlist: WatchlistStore,
    animeId: String,
    fallbackTitle: String,
    shareBase: String,
    onBack: () -> Unit,
    onPlay: (animeId: String, episode: Int, title: String) -> Unit
) {
    val vm: DetailViewModel =
        viewModel { DetailViewModel(api, progress, franchises) }

    // Switching season reloads this same screen with a different id.
    var shownId by remember(animeId) { mutableStateOf(animeId) }
    LaunchedEffect(shownId) { vm.load(shownId) }
    val state by vm.state.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshProgress() }

    val colors = LocalSlateColors.current
    val anime = state.anime
    val title = anime?.title?.best() ?: fallbackTitle
    val displayEpisodes = state.displayEpisodes

    val context = LocalContext.current
    val watchlistRevision by watchlist.revision.collectAsStateWithLifecycle()
    val saved = remember(watchlistRevision, shownId) { watchlist.contains(shownId, "ANIME") }
    val toggleSaved: () -> Unit = {
        watchlist.toggle(
            WatchlistItem(
                id = shownId,
                kind = "ANIME",
                title = title,
                poster = anime?.coverUrl
            )
        )
    }
    val share: () -> Unit = { shareText(context, "$title $shareBase/watch/$shownId") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        when {
            state.loading -> DetailLoading()

            anime == null ->
                DetailErrorState(
                    message = "Could not load this show",
                    onRetry = vm::retry
                )

            else -> {
                var about by rememberSaveable(shownId) { mutableStateOf(false) }
                val aired = state.releasedNumbers.isNotEmpty()
                val nextEpisode = state.nextEpisode()
                val primaryLabel =
                    when {
                        !aired -> "Not aired yet"
                        state.watched[nextEpisode] != null -> "Continue EP $nextEpisode"
                        else -> "Watch EP $nextEpisode"
                    }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    item {
                        DetailHero(
                            imageUrl = anime.bannerUrl ?: anime.backgroundUrl ?: anime.coverUrl,
                            title = title,
                            saved = saved,
                            onBack = onBack,
                            onToggleSaved = toggleSaved,
                            onShare = share
                        )
                    }

                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            DetailTitleBlock(
                                title = title,
                                rating = animeScoreText(anime.averageScore),
                                meta = animeMetaLine(anime),
                                genres = null
                            )
                            DetailActionRow(
                                primaryLabel = primaryLabel,
                                onPrimary = { onPlay(shownId, nextEpisode, title) },
                                primaryEnabled = aired,
                                saved = saved,
                                onToggleSaved = toggleSaved,
                                onShare = share
                            )
                            DetailTabs(about = about, onSelect = { about = it })
                            if (about) {
                                DetailAbout(
                                    synopsis = plainSynopsis(anime.description),
                                    facts = animeFacts(anime)
                                )
                            } else if (state.seasons.size > 1) {
                                SeasonRow(
                                    seasons = state.seasons,
                                    currentId = shownId,
                                    onSelectSeason = { seasonId -> shownId = seasonId },
                                    episodeCount = displayEpisodes.size
                                )
                            }
                        }
                    }

                    if (!about) {
                        item { Spacer(Modifier.height(10.dp)) }
                        if (displayEpisodes.isEmpty()) {
                            item {
                                Text(
                                    text = "No episodes available for this entry.",
                                    style = SlateTypography.MovieSynopsis,
                                    color = colors.text2,
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp,
                                        vertical = 12.dp
                                    )
                                )
                            }
                        } else {
                            items(state.ascendingEpisodes, key = { it.number }) { episode ->
                                val released = state.releasedNumbers.contains(episode.number)
                                EpisodeRow(
                                    episode = episode,
                                    fraction = state.watched[episode.number]?.fraction,
                                    released = released,
                                    current = released && episode.number == nextEpisode,
                                    fallbackThumbUrl =
                                        anime.coverUrl ?: anime.bannerUrl ?: anime.backgroundUrl,
                                    onClick = {
                                        // Use the season actually on screen, not the route we
                                        // arrived by.
                                        onPlay(
                                            shownId,
                                            episode.number,
                                            "$title · EP ${episode.number}"
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
