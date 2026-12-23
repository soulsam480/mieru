package cx.miruro.app.ui.media

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cx.miruro.app.data.Subtitle
import cx.miruro.app.data.embed.DirectProviders
import cx.miruro.app.data.embed.MirrorRankStore
import cx.miruro.app.data.embed.MirrorResolver
import cx.miruro.app.data.embed.MirrorSource
import cx.miruro.app.data.embed.MirrorSourceResolver
import cx.miruro.app.data.embed.PROVIDER_SESSION_TIMEOUT_MS
import cx.miruro.app.data.embed.ResolutionSession
import cx.miruro.app.data.embed.ResolutionState
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import cx.miruro.app.data.embed.SourceStream
import cx.miruro.app.data.embed.orderCachedSources
import cx.miruro.app.data.oneshows.MediaDetail
import cx.miruro.app.data.oneshows.MediaEpisode
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.OneShowsApi
import cx.miruro.app.data.oneshows.SeasonInfo
import cx.miruro.app.data.subtitles.OpenSubtitles
import cx.miruro.app.data.subtitles.SubtitleRefresh
import cx.miruro.app.data.subtitles.mergeSubtitleRefresh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    /** Every source known when playback was published; the first one is [resolved]. */
    val resolvedSources: List<SourceStream> = emptyList(),
    /** Progressive resolution that keeps appending sources in the player. */
    val resolvedSession: ResolutionSession? = null,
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

class ShowDetailViewModel(
    private val api: OneShowsApi,
    private val kind: MediaKind,
    private val mirrors: MirrorSourceResolver = MirrorResolver(),
    /** Safety cap for the first-source wait; defaults to the full session provider budget. */
    private val firstSourceTimeoutMs: Long = PROVIDER_SESSION_TIMEOUT_MS,
    private val staggerMs: Long = STAGGER_MS,
    private val maxConcurrent: Int = MAX_CONCURRENT,
    private val providerTimeoutMs: Long = PROVIDER_SESSION_TIMEOUT_MS
) : ViewModel() {

    private val _state = MutableStateFlow(ShowDetailUiState())
    val state: StateFlow<ShowDetailUiState> = _state.asStateFlow()

    private var mediaId = ""
    private var imdbIdCache: String? = null

    /** "Continue watching" may only auto-play once per visit, or Back would re-enter the player. */
    private var resumeHandled = false
    private var detailJob: Job? = null
    private var seasonJob: Job? = null
    private var activeSession: ResolutionSession? = null
    private val subtitleRefresh =
        SubtitleRefresh(viewModelScope) { season, episode -> subtitlesFor(season, episode) }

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
     * Plays a cached resolve when a cached source is still served; otherwise starts a progressive
     * resolve across every mirror and server. The first healthy stream opens playback, while the
     * session keeps filling the player and cache in the background.
     */
    fun resolvePlayback(
        context: android.content.Context,
        season: Int,
        episode: Int,
        startMs: Long = 0L
    ) {
        if (_state.value.resolving) return

        val startedAt = System.currentTimeMillis()
        val cacheKey = ResolvedPlaybackCache.Key(mediaId, kind.name, season, episode)
        val cached = ResolvedPlaybackCache.get(cacheKey)

        activeSession?.cancel()
        activeSession = null

        _state.update {
            it.copy(
                resolving = true,
                resolvingEpisode = if (kind == MediaKind.TV) episode else null,
                resolveError = null,
                resolved = null,
                resolvedSources = emptyList(),
                resolvedSession = null
            )
        }

        viewModelScope.launch {
            if (cached != null && cached.sources.isNotEmpty()) {
                val hit = healthyCached(cacheKey, cached)
                if (hit != null) {
                    publishCached(context, cacheKey, hit, season, episode, startMs, startedAt)
                    return@launch
                }
            }
            resolveFresh(context, cacheKey, season, episode, startMs, startedAt)
        }
    }

    /** Cached URLs expire too: offer every cached source, healthy ones first in rank order. */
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
            ResolvedPlaybackCache.demoteSource(key, source.stream.sourceId)
        }

        val ordered = orderCachedSources(checked)
        val winner = checked.firstOrNull { it.second }?.first
        if (winner == null) {
            ResolvedPlaybackCache.remove(key)
            return null
        }
        MirrorRankStore.markSuccess(winner.origin)
        return hit.copy(sources = ordered)
    }

    private suspend fun publishCached(
        context: android.content.Context,
        key: ResolvedPlaybackCache.Key,
        hit: ResolvedPlaybackCache.Hit,
        season: Int,
        episode: Int,
        startMs: Long,
        startedAt: Long
    ) {
        logD(
            "cache hit sources=${hit.sources.size} untried=${hit.untried.size} " +
                "+${System.currentTimeMillis() - startedAt}ms"
        )
        val session = startSession(context, key, hit.caption, hit.untried, createEntry = false)
        publish(hit, season, episode, startMs, session)
        // Cached tracks stay usable immediately; a background lookup fills or refreshes them.
        refreshSubtitles(key, season, episode)
    }

    private suspend fun resolveFresh(
        context: android.content.Context,
        key: ResolvedPlaybackCache.Key,
        season: Int,
        episode: Int,
        startMs: Long,
        startedAt: Long
    ) {
        // Subtitles do not depend on the mirrors, so they load while the session runs.
        val subtitles = subtitleRefresh.load(key, season, episode)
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
                            { if (DirectProviders.supports(it.url)) 0 else 1 },
                            { MirrorRankStore.sortKey(it.url) }
                        )
                    )
            val caption = if (kind == MediaKind.MOVIE) "Movie" else "S$season E$episode"
            val session =
                startSession(
                    context = context,
                    key = key,
                    caption = caption,
                    providers = ordered.map { MirrorSource(label = it.label, url = it.url) },
                    createEntry = true
                )
            if (session == null) {
                failResolve("No mirror returned a playlist")
                return
            }
            val snapshot =
                when (val wait = awaitFirstSource(session, firstSourceTimeoutMs)) {
                    is FirstSourceWait.Found -> wait.snapshot

                    FirstSourceWait.TimedOut -> {
                        logW(
                            "no mirror returned a playlist within ${firstSourceTimeoutMs}ms " +
                                "(${System.currentTimeMillis() - startedAt}ms from tap)"
                        )
                        failResolve("No mirror returned a playlist")
                        return
                    }

                    FirstSourceWait.FinishedEmpty -> {
                        logW(
                            "all mirrors settled with no playlist after " +
                                "${System.currentTimeMillis() - startedAt}ms"
                        )
                        failResolve("No mirror returned a playlist")
                        return
                    }
                }
            logD(
                "winner=${snapshot.sources.first().label} " +
                    "+${System.currentTimeMillis() - startedAt}ms from tap"
            )

            val cachedHit = ResolvedPlaybackCache.get(key)
            val hit =
                cachedHit
                    ?: ResolvedPlaybackCache.Hit(
                        sources = snapshot.sources,
                        caption = caption,
                        untried =
                            ordered
                                .filterNot { provider ->
                                    snapshot.sources.any { it.origin == provider.url }
                                }
                                .map { MirrorSource(label = it.label, url = it.url) }
                    )
            publish(hit, season, episode, startMs, session)

            val tracks =
                try {
                    subtitles.await()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    emptyList()
                }
            applySubtitles(key, season, episode, tracks)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            failResolve(error.message ?: "No mirror returned a playlist")
        } finally {
            if (subtitles.isActive) subtitles.cancel()
        }
    }

    private fun startSession(
        context: android.content.Context,
        key: ResolvedPlaybackCache.Key,
        caption: String,
        providers: List<MirrorSource>,
        createEntry: Boolean
    ): ResolutionSession? {
        val distinct = providers.distinctBy { it.url }
        if (distinct.isEmpty()) return null
        val session =
            ResolutionSession(
                key = key,
                caption = caption,
                providers = distinct,
                resolveProvider = { provider, emit ->
                    mirrors.streamSources(context, provider.url, provider.label, emit)
                },
                createEntry = createEntry,
                maxConcurrent = maxConcurrent,
                staggerMs = staggerMs,
                providerTimeoutMs = providerTimeoutMs
            )
        activeSession = session
        session.start()
        return session
    }

    private fun publish(
        hit: ResolvedPlaybackCache.Hit,
        season: Int,
        episode: Int,
        startMs: Long,
        session: ResolutionSession?
    ) {
        _state.update {
            it.copy(
                resolving = false,
                resolvingEpisode = null,
                resolved = hit.sources.firstOrNull()?.stream,
                resolvedSources = hit.sources,
                resolvedSession = session,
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

    /** Local unit tests have no Android logger; logging must never affect a resolve. */
    private fun logD(message: String) {
        runCatching { Log.d(TAG, message) }
    }

    private fun logW(message: String) {
        runCatching { Log.w(TAG, message) }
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

    /** Starts a shared background subtitle lookup; a second call for the same key reuses it. */
    private fun refreshSubtitles(key: ResolvedPlaybackCache.Key, season: Int, episode: Int) {
        subtitleRefresh.refresh(key, season, episode) { tracks ->
            applySubtitles(key, season, episode, tracks)
        }
    }

    /** Caches refreshed tracks and mirrors them into the detail state when still on that episode. */
    private fun applySubtitles(
        key: ResolvedPlaybackCache.Key,
        season: Int,
        episode: Int,
        fetched: List<Subtitle>
    ) {
        val existing = ResolvedPlaybackCache.get(key)?.subtitles.orEmpty()
        val merged = mergeSubtitleRefresh(existing, fetched)
        if (merged.isEmpty() || merged == existing) return
        ResolvedPlaybackCache.addSubtitles(key, merged)
        _state.update { current ->
            if (current.resolvedSeason == season && current.resolvedEpisode == episode) {
                current.copy(resolvedSubtitles = merged)
            } else {
                current
            }
        }
    }

    fun resumeOnce(context: android.content.Context, target: ResumeTarget) {
        if (resumeHandled) return
        resumeHandled = true
        if (kind == MediaKind.TV) selectSeason(target.season)
        resolvePlayback(context, target.season, target.episode, target.startMs)
    }

    fun consumeResolved() {
        _state.update {
            it.copy(
                resolved = null,
                resolvedSources = emptyList(),
                resolvedSession = null
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        // If playback never claimed the session, leaving the detail screen stops its WebViews.
        activeSession?.cancelIfNotHandedOff()
    }

    private companion object {
        const val TAG = "ShowDetail"
        const val STAGGER_MS = 200L
        const val MAX_CONCURRENT = 4
    }
}

/** Outcome of waiting for a session's first source or its completion. */
internal sealed interface FirstSourceWait {
    data class Found(val snapshot: ResolutionState) : FirstSourceWait

    data object FinishedEmpty : FirstSourceWait

    data object TimedOut : FirstSourceWait
}

/**
 * Waits for the first healthy source or for every provider to settle. The default cap is the
 * full session provider budget, not a fixed 30s race, so slow WebView profiles (up to 90s each,
 * 151.67s worst-case queue under 180s) are not cancelled before they can finish. A timed-out wait
 * cancels the live session so its jobs and WebViews do not leak; a session that settles with no
 * sources fails promptly without waiting for the cap.
 */
internal suspend fun awaitFirstSource(
    session: ResolutionSession,
    timeoutMs: Long = PROVIDER_SESSION_TIMEOUT_MS
): FirstSourceWait {
    val snapshot =
        withTimeoutOrNull(timeoutMs) {
            session.state.first { it.sources.isNotEmpty() || it.finished }
        }
    return when {
        snapshot == null -> {
            session.cancel()
            FirstSourceWait.TimedOut
        }

        snapshot.sources.isEmpty() -> FirstSourceWait.FinishedEmpty

        else -> FirstSourceWait.Found(snapshot)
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
