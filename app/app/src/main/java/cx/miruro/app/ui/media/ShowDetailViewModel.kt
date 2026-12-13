package cx.miruro.app.ui.media

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cx.miruro.app.data.Subtitle
import cx.miruro.app.data.embed.MirrorRankStore
import cx.miruro.app.data.embed.MirrorResolver
import cx.miruro.app.data.embed.MirrorSource
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import cx.miruro.app.data.embed.SourceStream
import cx.miruro.app.data.embed.VidrockResolver
import cx.miruro.app.data.oneshows.EmbedProvider
import cx.miruro.app.data.oneshows.MediaDetail
import cx.miruro.app.data.oneshows.MediaEpisode
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.OneShowsApi
import cx.miruro.app.data.oneshows.SeasonInfo
import cx.miruro.app.data.subtitles.OpenSubtitles
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

data class ShowDetailUiState(
    val detail: MediaDetail? = null,
    val selectedSeason: Int? = null,
    val episodes: List<MediaEpisode> = emptyList(),
    val loading: Boolean = true,
    val episodesLoading: Boolean = false,
    val error: String? = null,
    val episodesError: String? = null,
    val resolving: Boolean = false,
    /** The episode whose tap started the resolve, for its row spinner. */
    val resolvingEpisode: Int? = null,
    val resolved: ResolvedEmbed? = null,
    /** "S1 E1" or "Movie": what the player puts under the title, next to the mirror. */
    val resolvedCaption: String? = null,
    val resolvedSeason: Int = 0,
    val resolvedEpisode: Int = 0,
    /** Where the player should start: non-zero when resuming from Continue watching. */
    val resolvedStartMs: Long = 0L,
    /** Mirrors still to try: the player resolves them behind playback. */
    val resolvedAlternates: List<MirrorSource> = emptyList(),
    val resolvedSubtitles: List<Subtitle> = emptyList(),
    val resolveError: String? = null
)

class ShowDetailViewModel(private val api: OneShowsApi, private val kind: MediaKind) : ViewModel() {

    private val mirrors = MirrorResolver()

    private val _state = MutableStateFlow(ShowDetailUiState())
    val state: StateFlow<ShowDetailUiState> = _state.asStateFlow()

    private var mediaId = ""
    private var imdbIdCache: String? = null

    /** "Continue watching" may only auto-play once per visit, or Back would re-enter the player. */
    private var resumeHandled = false
    private var detailJob: Job? = null
    private var seasonJob: Job? = null

    fun load(id: String) {
        mediaId = id
        detailJob?.cancel()
        seasonJob?.cancel()
        _state.update { it.copy(loading = true, error = null) }

        detailJob =
            viewModelScope.launch {
                runCatching { api.detail(id, kind) }
                    .onSuccess { detail ->
                        val season = defaultSeason(detail.seasons)
                        _state.update {
                            it.copy(
                                detail = detail,
                                loading = false,
                                error = null,
                                selectedSeason = season?.number,
                                episodes = emptyList(),
                                episodesError = null
                            )
                        }
                        if (detail.kind == MediaKind.TV && season != null) {
                            loadSeason(id, season.number)
                        }
                    }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        _state.update {
                            it.copy(
                                loading = false,
                                error = error.message ?: error.javaClass.simpleName
                            )
                        }
                    }
            }
    }

    fun selectSeason(number: Int) {
        if (_state.value.selectedSeason == number) return
        loadSeason(mediaId, number)
    }

    fun retry() {
        load(mediaId)
    }

    fun retryEpisodes() {
        val season = _state.value.selectedSeason ?: return
        loadSeason(mediaId, season)
    }

    private fun loadSeason(id: String, number: Int) {
        seasonJob?.cancel()
        _state.update {
            it.copy(selectedSeason = number, episodesLoading = true, episodesError = null)
        }

        seasonJob =
            viewModelScope.launch {
                runCatching { api.season(id, number) }
                    .onSuccess { episodes ->
                        _state.update {
                            it.copy(
                                episodes = episodes,
                                episodesLoading = false,
                                episodesError = null
                            )
                        }
                    }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        _state.update {
                            it.copy(
                                episodesLoading = false,
                                episodesError = error.message ?: error.javaClass.simpleName
                            )
                        }
                    }
            }
    }

    /**
     * Plays a cached resolve when its first-ranked source is still served; otherwise races the
     * mirrors: direct ones over HTTP, the rest in parallel hidden WebViews, first healthy wins.
     */
    fun resolvePlayback(
        context: android.content.Context,
        season: Int,
        episode: Int,
        startMs: Long = 0L
    ) {
        if (_state.value.resolving) return

        val cacheKey = ResolvedPlaybackCache.Key(mediaId, kind.name, season, episode)
        val cached = ResolvedPlaybackCache.get(cacheKey)

        _state.update {
            it.copy(
                resolving = true,
                resolvingEpisode = if (kind == MediaKind.TV) episode else null,
                resolveError = null,
                resolved = null
            )
        }

        viewModelScope.launch {
            if (cached != null && cached.sources.isNotEmpty()) {
                val hit = healthyCached(cacheKey, cached)
                if (hit != null) {
                    publish(hit, season, episode, startMs)
                    return@launch
                }
            }
            resolveFresh(context, cacheKey, season, episode, startMs)
        }
    }

    /** Cached URLs expire too: offer the best-ranked one that still answers, and retire the rest. */
    private suspend fun healthyCached(
        key: ResolvedPlaybackCache.Key,
        hit: ResolvedPlaybackCache.Hit
    ): ResolvedPlaybackCache.Hit? {
        val ranked = hit.sources.sortedBy { MirrorRankStore.sortKey(it.origin) }
        val checked: List<Pair<SourceStream, Boolean>> =
            coroutineScope {
                val scope = this
                ranked
                    .map { source -> scope.async { source to mirrors.isHealthy(source.stream) } }
                    .awaitAll()
            }

        checked.filterNot { it.second }.forEach { (source, _) ->
            MirrorRankStore.markFailure(source.origin)
            ResolvedPlaybackCache.demote(key, source.label)
        }

        val winner = checked.firstOrNull { it.second }?.first
        if (winner == null) {
            ResolvedPlaybackCache.remove(key)
            return null
        }
        MirrorRankStore.markSuccess(winner.origin)
        return hit.copy(
            sources = listOf(winner) + hit.sources.filterNot { it.label == winner.label }
        )
    }

    private suspend fun resolveFresh(
        context: android.content.Context,
        key: ResolvedPlaybackCache.Key,
        season: Int,
        episode: Int,
        startMs: Long
    ) {
        // Subtitles do not depend on the mirrors, so they load while the race runs.
        val subtitles = viewModelScope.async { subtitlesFor(season, episode) }
        try {
            val providers =
                try {
                    api.embedProviders(mediaId, kind, season, episode)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
            if (providers.isNullOrEmpty()) {
                failResolve("No mirrors found")
                return
            }

            // Direct pages start first: they are the fast path, and rank only orders the WebViews.
            val ordered =
                providers
                    .distinctBy { it.url }
                    .sortedWith(
                        compareBy(
                            { if (VidrockResolver.supports(it.url)) 0 else 1 },
                            { MirrorRankStore.sortKey(it.url) }
                        )
                    )
            val outcome = race(context, ordered)
            if (outcome == null) {
                failResolve("No mirror returned a playlist")
                return
            }

            val tracks =
                try {
                    subtitles.await()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    emptyList()
                }

            val caption = if (kind == MediaKind.MOVIE) "Movie" else "S$season E$episode"
            val hit =
                ResolvedPlaybackCache.Hit(
                    sources =
                        outcome.streams.map {
                            SourceStream(
                                label = it.provider,
                                stream = it,
                                origin = outcome.provider.url
                            )
                        },
                    caption = caption,
                    untried =
                        ordered
                            .filter { it.url != outcome.provider.url && it.url !in outcome.failed }
                            .map { MirrorSource(label = it.label, url = it.url) },
                    subtitles = tracks
                )
            ResolvedPlaybackCache.put(key, hit)
            publish(hit, season, episode, startMs)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            failResolve(error.message ?: "No mirror returned a playlist")
        } finally {
            if (subtitles.isActive) subtitles.cancel()
        }
    }

    /**
     * At most [MAX_CONCURRENT_MIRRORS] page resolves run at once, and the whole race is capped.
     * WebViews are staggered slightly because four Chromium starts on one frame is worse than a
     * few hundred milliseconds of spacing.
     */
    private suspend fun race(
        context: android.content.Context,
        providers: List<EmbedProvider>
    ): RaceOutcome? = withTimeoutOrNull(RACE_TIMEOUT_MS) {
        coroutineScope {
            val winner = CompletableDeferred<RaceOutcome?>()
            val failed = Collections.synchronizedSet(mutableSetOf<String>())
            val permits = Semaphore(MAX_CONCURRENT_MIRRORS)

            val jobs =
                providers.mapIndexed { index, provider ->
                    launch {
                        if (!VidrockResolver.supports(provider.url)) {
                            delay(minOf(index, MAX_CONCURRENT_MIRRORS - 1) * STAGGER_MS)
                        }
                        permits.withPermit {
                            val streams = mirrors.sources(context, provider.url, provider.label)
                            if (streams.isEmpty()) {
                                failed += provider.url
                            } else {
                                winner.complete(
                                    RaceOutcome(
                                        provider = provider,
                                        streams = streams,
                                        failed = synchronized(failed) { failed.toSet() }
                                    )
                                )
                            }
                        }
                    }
                }

            launch {
                jobs.joinAll()
                winner.complete(null)
            }
            winner.await()
        }
    }

    private fun publish(hit: ResolvedPlaybackCache.Hit, season: Int, episode: Int, startMs: Long) {
        _state.update {
            it.copy(
                resolving = false,
                resolvingEpisode = null,
                resolved = hit.sources.firstOrNull()?.stream,
                resolvedCaption = hit.caption,
                resolvedSeason = season,
                resolvedEpisode = episode,
                resolvedStartMs = startMs,
                resolvedAlternates = hit.untried,
                resolvedSubtitles = hit.subtitles,
                resolveError = null
            )
        }
    }

    private fun failResolve(message: String) {
        _state.update {
            it.copy(resolving = false, resolvingEpisode = null, resolveError = message)
        }
    }

    /** IMDb id first, then every track OpenSubtitles has for this episode. */
    private suspend fun subtitlesFor(season: Int, episode: Int): List<Subtitle> {
        val imdb =
            imdbIdCache ?: api.imdbId(mediaId, kind)?.also { imdbIdCache = it }
                ?: return emptyList()
        val forEpisode = if (kind == MediaKind.MOVIE) null else episode
        val tracks =
            OpenSubtitles.search(
                imdbId = imdb,
                season = if (kind == MediaKind.MOVIE) null else season,
                episode = forEpisode
            )
        return tracks
    }

    fun resumeOnce(context: android.content.Context, target: ResumeTarget) {
        if (resumeHandled) return
        resumeHandled = true
        if (kind == MediaKind.TV) selectSeason(target.season)
        resolvePlayback(context, target.season, target.episode, target.startMs)
    }

    fun consumeResolved() {
        _state.update { it.copy(resolved = null) }
    }

    private data class RaceOutcome(
        val provider: EmbedProvider,
        val streams: List<ResolvedEmbed>,
        /** Mirrors that answered with no healthy playlist, so the player need not retry them. */
        val failed: Set<String>
    )

    private companion object {
        const val MAX_CONCURRENT_MIRRORS = 4
        const val STAGGER_MS = 200L
        const val RACE_TIMEOUT_MS = 30_000L
    }
}

/**
 * Season 1 when it has episodes
 *
 * Season 0 holds specials and some entries ship empty placeholder seasons.
 */
internal fun defaultSeason(seasons: List<SeasonInfo>): SeasonInfo? =
    seasons.firstOrNull { it.number == 1 && it.episodeCount > 0 }
        ?: seasons.firstOrNull { it.episodeCount > 0 }
        ?: seasons.firstOrNull()
