package cx.miruro.app.ui.media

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cx.miruro.app.data.ProgressStore
import cx.miruro.app.data.WatchlistItem
import cx.miruro.app.data.WatchlistStore
import cx.miruro.app.data.embed.PlaybackRequest
import cx.miruro.app.data.embed.SourceStream
import cx.miruro.app.data.oneshows.MediaDetail
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.OneShowsApi
import cx.miruro.app.ui.LocalSlateColors
import cx.miruro.app.ui.SlateTypography
import cx.miruro.app.ui.components.shareText
import cx.miruro.app.ui.detail.DetailAbout
import cx.miruro.app.ui.detail.DetailActionRow
import cx.miruro.app.ui.detail.DetailErrorState
import cx.miruro.app.ui.detail.DetailHero
import cx.miruro.app.ui.detail.DetailLoading
import cx.miruro.app.ui.detail.DetailTabs
import cx.miruro.app.ui.detail.DetailTextAction
import cx.miruro.app.ui.detail.DetailTitleBlock

/** Where "Continue watching" wants playback to resume. */
data class ResumeTarget(val season: Int, val episode: Int, val startMs: Long)

@Composable
fun ShowDetailScreen(
    api: OneShowsApi,
    mediaId: String,
    kind: MediaKind,
    fallbackTitle: String,
    progress: ProgressStore,
    watchlist: WatchlistStore,
    shareBase: String,
    onBack: () -> Unit,
    onPlay: (PlaybackRequest) -> Unit,
    resume: ResumeTarget? = null
) {
    val vm: ShowDetailViewModel =
        viewModel(key = "media-detail-${kind.name}-$mediaId") {
            ShowDetailViewModel(api, kind, progress)
        }

    LaunchedEffect(mediaId) { vm.load(mediaId) }
    val state by vm.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshProgress() }
    val context = LocalContext.current
    val detail = state.detail

    val resolved = state.resolved
    val watchlistRevision by watchlist.revision.collectAsStateWithLifecycle()
    val saved =
        remember(watchlistRevision, mediaId, kind) { watchlist.contains(mediaId, kind.name) }
    val shareUrl =
        if (kind == MediaKind.MOVIE) "$shareBase/movies/$mediaId" else "$shareBase/tv/$mediaId"
    LaunchedEffect(resolved) {
        if (resolved != null) {
            val sources =
                state.resolvedSources.ifEmpty {
                    listOf(SourceStream(label = resolved.provider, stream = resolved))
                }
            onPlay(
                PlaybackRequest(
                    stream = resolved,
                    title = detail?.title ?: fallbackTitle,
                    caption = state.resolvedCaption.orEmpty(),
                    mediaId = mediaId,
                    kind = kind.name,
                    poster = detail?.posterUrl,
                    season = state.resolvedSeason,
                    episode = state.resolvedEpisode,
                    startMs = state.resolvedStartMs,
                    sources = sources,
                    alternates = state.resolvedAlternates,
                    session = state.resolvedSession,
                    subtitles = state.resolvedSubtitles
                )
            )
            vm.consumeResolved()
        }
    }

    // Tapped from Continue watching: land on the right season and pick up where it stopped. The
    // ViewModel makes this one-shot so returning from the player does not immediately replay.
    LaunchedEffect(detail?.id, resume) {
        if (detail == null || resume == null) return@LaunchedEffect
        vm.resumeOnce(context, resume)
    }

    val colors = LocalSlateColors.current
    val title = detail?.title ?: fallbackTitle
    val toggleSaved: () -> Unit = {
        watchlist.toggle(
            WatchlistItem(
                id = mediaId,
                kind = kind.name,
                title = title,
                poster = detail?.posterUrl
            )
        )
    }
    val share: () -> Unit = { shareText(context, "$title $shareUrl") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        when {
            state.loading && detail == null -> DetailLoading()

            detail == null ->
                DetailErrorState(
                    message = "Could not load this title",
                    detail = state.error,
                    onRetry = vm::retry
                )

            detail.kind == MediaKind.MOVIE ->
                MovieDetail(
                    detail = detail,
                    resolving = state.resolving,
                    resolveError = state.resolveError,
                    saved = saved,
                    onBack = onBack,
                    onToggleSaved = toggleSaved,
                    onShare = share,
                    onPlayMovie = { vm.resolvePlayback(context, season = 0, episode = 1) }
                )

            else ->
                TvDetail(
                    detail = detail,
                    state = state,
                    saved = saved,
                    onBack = onBack,
                    onToggleSaved = toggleSaved,
                    onShare = share,
                    onResolve = { season, episode, startMs ->
                        vm.resolvePlayback(context, season, episode, startMs)
                    },
                    onSelectSeason = vm::selectSeason,
                    onRetryEpisodes = vm::retryEpisodes
                )
        }
    }
}

@Composable
private fun MovieDetail(
    detail: MediaDetail,
    resolving: Boolean,
    resolveError: String?,
    saved: Boolean,
    onBack: () -> Unit,
    onToggleSaved: () -> Unit,
    onShare: () -> Unit,
    onPlayMovie: () -> Unit
) {
    val colors = LocalSlateColors.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 8.dp)
    ) {
        item {
            DetailHero(
                imageUrl = detail.backdropUrl ?: detail.posterUrl,
                title = detail.title,
                saved = saved,
                onBack = onBack,
                onToggleSaved = onToggleSaved,
                onShare = onShare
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
                    title = detail.title,
                    rating = scoreText(detail.score),
                    meta = movieMetaLine(detail),
                    genres = mediaGenresLine(detail)
                )
                if (detail.overview.isNotBlank()) {
                    Text(
                        text = detail.overview,
                        style = SlateTypography.MovieSynopsis,
                        color = colors.text2
                    )
                }
                DetailActionRow(
                    primaryLabel = if (resolving) "Resolving…" else "Play movie",
                    onPrimary = onPlayMovie,
                    primaryEnabled = !resolving,
                    saved = saved,
                    onToggleSaved = onToggleSaved,
                    onShare = onShare
                )
                resolveError?.let { failure ->
                    Text(
                        text = failure,
                        style = SlateTypography.Info,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                ShowDetailMovieFacts(detail)
            }
        }
    }
}

@Composable
private fun TvDetail(
    detail: MediaDetail,
    state: ShowDetailUiState,
    saved: Boolean,
    onBack: () -> Unit,
    onToggleSaved: () -> Unit,
    onShare: () -> Unit,
    onResolve: (season: Int, episode: Int, startMs: Long) -> Unit,
    onSelectSeason: (Int) -> Unit,
    onRetryEpisodes: () -> Unit
) {
    val colors = LocalSlateColors.current
    val target = state.playTarget ?: TvPlayTarget(season = 1, episode = 1, startMs = 0L)
    val seasonNumber = state.selectedSeason ?: 1
    var about by rememberSaveable(detail.id) { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 8.dp)
    ) {
        item {
            DetailHero(
                imageUrl = detail.backdropUrl ?: detail.posterUrl,
                title = detail.title,
                saved = saved,
                onBack = onBack,
                onToggleSaved = onToggleSaved,
                onShare = onShare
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
                    title = detail.title,
                    rating = scoreText(detail.score),
                    meta = tvMetaLine(detail),
                    genres = mediaGenresLine(detail)
                )
                DetailActionRow(
                    primaryLabel = if (state.resolving) "Resolving…" else tvPlayLabel(target),
                    onPrimary = { onResolve(target.season, target.episode, target.startMs) },
                    primaryEnabled = !state.resolving,
                    saved = saved,
                    onToggleSaved = onToggleSaved,
                    onShare = onShare
                )
                state.resolveError?.let { failure ->
                    Text(
                        text = failure,
                        style = SlateTypography.Info,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                DetailTabs(about = about, onSelect = { about = it })
                if (about) {
                    DetailAbout(
                        synopsis = detail.overview,
                        facts = tvFacts(detail)
                    )
                } else if (detail.seasons.isNotEmpty()) {
                    ShowDetailSeasonRow(
                        seasons = detail.seasons,
                        selected = state.selectedSeason,
                        onSelect = onSelectSeason,
                        episodeCount = state.displayEpisodes.size
                    )
                }
            }
        }
        if (!about) {
            item { Spacer(Modifier.height(10.dp)) }
            when {
                state.episodesError != null ->
                    item {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Could not load episodes",
                                style = SlateTypography.MovieSynopsis,
                                color = colors.text2
                            )
                            DetailTextAction(label = "Retry", onClick = onRetryEpisodes)
                        }
                    }

                state.episodesLoading ->
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                color = colors.accent,
                                strokeWidth = 2.dp
                            )
                        }
                    }

                state.ascendingEpisodes.isEmpty() ->
                    item {
                        Text(
                            text = "No episodes listed for this season.",
                            style = SlateTypography.MovieSynopsis,
                            color = colors.text2,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    }

                else ->
                    items(state.ascendingEpisodes, key = { it.number }) { episode ->
                        val current =
                            state.selectedSeason == target.season &&
                                episode.number == target.episode
                        ShowDetailEpisodeRow(
                            episode = episode,
                            seasonNumber = seasonNumber,
                            fraction = state.watched[episode.number]?.fraction,
                            enabled = !state.resolving,
                            loading = state.resolvingEpisode == episode.number,
                            current = current,
                            fallbackThumbUrl = detail.posterUrl,
                            onPlay = {
                                onResolve(
                                    seasonNumber,
                                    episode.number,
                                    resumeStartMs(state.watched, episode.number)
                                )
                            }
                        )
                    }
            }
        }
    }
}
