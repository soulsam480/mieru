package cx.miruro.app.ui.media

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cx.miruro.app.data.EpisodeProgress
import cx.miruro.app.data.ProgressStore
import cx.miruro.app.data.Subtitle
import cx.miruro.app.data.embed.MirrorResolver
import cx.miruro.app.data.embed.MirrorSource
import cx.miruro.app.data.embed.MirrorSourceResolver
import cx.miruro.app.data.embed.PROVIDER_SESSION_TIMEOUT_MS
import cx.miruro.app.data.embed.ResolutionSession
import cx.miruro.app.data.embed.ResolvedEmbed
import cx.miruro.app.data.embed.SourceStream
import cx.miruro.app.data.oneshows.MediaDetail
import cx.miruro.app.data.oneshows.MediaEpisode
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.OneShowsApi
import cx.miruro.app.data.oneshows.SeasonInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ShowDetailUiState(
    val detail: MediaDetail? = null,
    val selectedSeason: Int? = null,
    val episodes: List<MediaEpisode> = emptyList(),
    /** Saved progress for the selected season's episode rows, keyed by episode number. */
    val watched: Map<Int, EpisodeProgress> = emptyMap(),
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
    val resolveError: String? = null,
    /** Primary Continue target for TV; null until the detail loads. */
    val playTarget: TvPlayTarget? = null
) {
    /** Newest-first rows for display; [episodes] stays ascending for playback navigation. */
    val displayEpisodes: List<MediaEpisode>
        get() = episodes.sortedByDescending { it.number }

    /** Rows in the order the detail page renders them: lowest episode number first. */
    val ascendingEpisodes: List<MediaEpisode>
        get() = displayEpisodes.sortedBy { it.number }
}

class ShowDetailViewModel(
    private val api: OneShowsApi,
    private val kind: MediaKind,
    private val progress: ProgressStore,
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
    private var resolver: PlaybackResolver? = null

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
                        val target =
                            if (detail.kind == MediaKind.TV) {
                                playTargetFor(id, detail.seasons, season?.number, emptyList())
                            } else {
                                null
                            }
                        _state.update {
                            it.copy(
                                detail = detail,
                                loading = false,
                                error = null,
                                selectedSeason = season?.number,
                                episodes = emptyList(),
                                watched = emptyMap(),
                                episodesError = null,
                                playTarget = target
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

    fun refreshProgress() {
        val current = _state.value
        val season = current.selectedSeason ?: return
        val watched = watchedByEpisode(progress, kind, mediaId, season, current.episodes)
        _state.update { state ->
            if (state.selectedSeason == season) {
                val target =
                    if (kind == MediaKind.TV) {
                        playTargetFor(
                            mediaId,
                            state.detail?.seasons.orEmpty(),
                            season,
                            state.episodes
                        )
                    } else {
                        state.playTarget
                    }
                state.copy(watched = watched, playTarget = target)
            } else {
                state
            }
        }
    }

    /** The TV Continue target recomputed from saved progress across every season. */
    private fun playTargetFor(
        id: String,
        seasons: List<SeasonInfo>,
        selectedSeason: Int?,
        episodes: List<MediaEpisode>
    ): TvPlayTarget = tvPlayTarget(seasons, selectedSeason, episodes) { season, episode ->
        progress.progressOf(kind.name, id, season, episode)
    }

    private fun loadSeason(id: String, number: Int) {
        seasonJob?.cancel()
        _state.update {
            it.copy(
                selectedSeason = number,
                episodesLoading = true,
                episodesError = null,
                watched = emptyMap()
            )
        }

        seasonJob =
            viewModelScope.launch {
                runCatching { api.season(id, number) }
                    .onSuccess { episodes ->
                        val watched =
                            watchedByEpisode(progress, kind, id, number, episodes)
                        _state.update { state ->
                            val target =
                                if (kind == MediaKind.TV) {
                                    playTargetFor(
                                        id,
                                        state.detail?.seasons.orEmpty(),
                                        number,
                                        episodes
                                    )
                                } else {
                                    state.playTarget
                                }
                            state.copy(
                                episodes = episodes,
                                watched = watched,
                                episodesLoading = false,
                                episodesError = null,
                                playTarget = target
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

    private fun resolverFor(): PlaybackResolver {
        val existing = resolver
        if (existing != null && existing.mediaId == mediaId) return existing
        existing?.cancelIfNotHandedOff()
        return PlaybackResolver(
            scope = viewModelScope,
            api = api,
            mediaId = mediaId,
            kind = kind,
            mirrors = mirrors,
            firstSourceTimeoutMs = firstSourceTimeoutMs,
            staggerMs = staggerMs,
            maxConcurrent = maxConcurrent,
            providerTimeoutMs = providerTimeoutMs
        )
            .also { resolver = it }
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

        resolverFor()
            .resolve(
                context = context,
                season = season,
                episode = episode,
                startMs = startMs,
                onPublish = { result ->
                    _state.update {
                        it.copy(
                            resolving = false,
                            resolvingEpisode = null,
                            resolved = result.stream,
                            resolvedSources = result.sources,
                            resolvedSession = result.session,
                            resolvedCaption = result.caption,
                            resolvedSeason = result.season,
                            resolvedEpisode = result.episode,
                            resolvedStartMs = result.startMs,
                            resolvedAlternates = result.untried,
                            resolvedSubtitles = result.subtitles,
                            resolveError = null
                        )
                    }
                },
                onSubtitles = { _, seasonResolved, episodeResolved, merged ->
                    _state.update { current ->
                        if (
                            current.resolvedSeason == seasonResolved &&
                            current.resolvedEpisode == episodeResolved
                        ) {
                            current.copy(resolvedSubtitles = merged)
                        } else {
                            current
                        }
                    }
                },
                onFailure = { message ->
                    _state.update {
                        it.copy(
                            resolving = false,
                            resolvingEpisode = null,
                            resolveError = message
                        )
                    }
                }
            )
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
        resolver?.cancelIfNotHandedOff()
    }

    private companion object {
        const val STAGGER_MS = 200L
        const val MAX_CONCURRENT = 4
    }
}

/** Saved progress for the rows of one season, keyed by episode number. */
internal fun watchedByEpisode(
    progress: ProgressStore,
    kind: MediaKind,
    mediaId: String,
    season: Int,
    episodes: List<MediaEpisode>
): Map<Int, EpisodeProgress> = episodes
    .mapNotNull { episode ->
        progress.progressOf(kind.name, mediaId, season, episode.number)?.let {
            episode.number to it
        }
    }
    .toMap()

/** Where tapping an episode row should resume; a finished episode replays from the start. */
internal fun resumeStartMs(watched: Map<Int, EpisodeProgress>, episode: Int): Long {
    val saved = watched[episode] ?: return 0L
    return if (saved.isFinished) 0L else saved.positionMs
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

/** Where the TV detail's primary Continue button starts; [startMs] resumes saved progress. */
data class TvPlayTarget(
    val season: Int,
    val episode: Int,
    val startMs: Long,
    /** True when the target was picked from a saved progress entry. */
    val hasProgress: Boolean = false
)

/**
 * The TV resume target: the first episode (season order, then episode number) with unfinished
 * saved progress, else season 1 episode 1. Seasons other than the selected one only know their
 * reported episode count, so those numbers are the candidates for their progress entries.
 */
internal fun tvPlayTarget(
    seasons: List<SeasonInfo>,
    selectedSeason: Int?,
    selectedEpisodes: List<MediaEpisode>,
    progressOf: (season: Int, episode: Int) -> EpisodeProgress?
): TvPlayTarget {
    val positive = seasons.filter { it.number > 0 }
    val ordered = (if (positive.isNotEmpty()) positive else seasons).sortedBy { it.number }
    for (season in ordered) {
        val numbers =
            when {
                season.number == selectedSeason && selectedEpisodes.isNotEmpty() ->
                    selectedEpisodes.map { it.number }.sorted()

                season.episodeCount > 0 -> (1..season.episodeCount).toList()

                else -> emptyList()
            }
        for (episode in numbers) {
            val saved = progressOf(season.number, episode) ?: continue
            if (!saved.isFinished) {
                return TvPlayTarget(
                    season = season.number,
                    episode = episode,
                    startMs = resumeStartMs(mapOf(episode to saved), episode),
                    hasProgress = true
                )
            }
        }
    }
    val fallbackSeason =
        seasons.firstOrNull { it.number == 1 }?.number
            ?: ordered.firstOrNull()?.number
            ?: 1
    return TvPlayTarget(season = fallbackSeason, episode = 1, startMs = 0L)
}
