package cx.miruro.app.ui.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cx.miruro.app.data.Episode
import cx.miruro.app.data.MiruroApi
import cx.miruro.app.data.PlaybackPrefsStore
import cx.miruro.app.data.ProgressStore
import cx.miruro.app.data.ResolvedStream
import cx.miruro.app.data.SkipTime
import cx.miruro.app.data.StreamOption
import cx.miruro.app.data.StreamPicker
import cx.miruro.app.data.displayTitle
import cx.miruro.app.data.embed.PlaybackRequest
import cx.miruro.app.data.embed.ResolutionSession
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import cx.miruro.app.data.embed.SourceSelector
import cx.miruro.app.data.embed.appendEmbedOptions
import cx.miruro.app.data.embed.episodeCaption
import cx.miruro.app.data.embed.initialEmbedOptions
import cx.miruro.app.data.embed.pendingSourceLabels
import cx.miruro.app.data.embed.unavailableSourceLabels
import cx.miruro.app.data.nextEpisodeNumber
import cx.miruro.app.data.oneshows.EpisodeDirection
import cx.miruro.app.data.oneshows.EpisodeTarget
import cx.miruro.app.data.oneshows.MediaEpisode
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.OneShowsApi
import cx.miruro.app.data.oneshows.SeasonInfo
import cx.miruro.app.data.oneshows.adjacentSeasonNumber
import cx.miruro.app.data.oneshows.tvEpisodeNeighbor
import cx.miruro.app.data.oneshows.tvNavigationEnabled
import cx.miruro.app.data.parseSkipTimes
import cx.miruro.app.data.previousEpisodeNumber
import cx.miruro.app.ui.media.PlaybackResolver
import cx.miruro.app.ui.media.ResolvedPlayback
import cx.miruro.app.ui.media.watchedByEpisode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlayerUiState(
    val episode: Int = 1,
    val season: Int = 0,
    /** "ANIME", "TV" or "MOVIE"; drives which navigation and resolution path is active. */
    val kind: String = MediaKind.ANIME.name,
    val mediaId: String = "",
    val title: String = "",
    /** "S1 E1" or "Movie" for 1waves playback; null keeps the anime "EP n" label. */
    val caption: String? = null,
    /** Current episode name when the catalogue has it; shown after the caption. */
    val episodeTitle: String? = null,
    val poster: String? = null,
    /** True when playback came through 1waves embed resolution. */
    val embedPlayback: Boolean = false,
    val previousTarget: EpisodeTarget? = null,
    val nextTarget: EpisodeTarget? = null,
    val episodes: List<Episode> = emptyList(),
    /** Intro/outro windows the provider marked for [episode]. Empty when it published none. */
    val skipTimes: List<SkipTime> = emptyList(),
    val options: List<StreamOption> = emptyList(),
    /** Provider labels still resolving; shown as pending rows in the Sources sheet. */
    val pendingSources: List<String> = emptyList(),
    /** Provider labels that finished with no healthy source; shown as disabled rows. */
    val unavailableSources: List<String> = emptyList(),
    val selected: Int = 0,
    val startPositionMs: Long = 0L,
    val artworkUrl: String? = null,
    /** Bumped when subtitles arrive after playback started, so the screen can re-attach them. */
    val subtitleRevision: Int = 0,
    /** Bumped by an explicit retry of the current source, so the screen re-opens it. */
    val reopenRevision: Int = 0,
    /** Option the screen should auto-switch to once the previous source arrives late. */
    val autoSelect: Int? = null,
    /** Seconds left on the up-next card; null when no card is showing. */
    val upNextSeconds: Int? = null,
    /** Short non-blocking notice, such as a preferred-source auto switch. */
    val sourceNotice: String? = null,
    val loading: Boolean = true,
    val error: String? = null
) {
    val stream: ResolvedStream? get() = options.getOrNull(selected)?.stream

    /** Cache identity of the episode currently on screen, when using 1waves playback. */
    val cacheKey: ResolvedPlaybackCache.Key?
        get() =
            if (embedPlayback) {
                ResolvedPlaybackCache.Key(mediaId, kind, season, episode)
            } else {
                null
            }

    val isTvEmbed: Boolean get() = tvNavigationEnabled(kind, embedPlayback)

    /** Identity of the current episode across season changes, for screen effects. */
    val playbackKey: String get() = "$kind|$mediaId|$season|$episode"
}

/** Resets episode-scoped playback state when moving to [target] in place. */
internal fun PlayerUiState.forEpisode(
    target: EpisodeTarget,
    caption: String,
    startMs: Long
): PlayerUiState = copy(
    season = target.season,
    episode = target.episode,
    caption = caption,
    episodeTitle = null,
    startPositionMs = startMs,
    options = emptyList(),
    pendingSources = emptyList(),
    unavailableSources = emptyList(),
    selected = 0,
    skipTimes = emptyList(),
    loading = true,
    error = null,
    reopenRevision = 0,
    subtitleRevision = 0,
    autoSelect = null,
    upNextSeconds = null,
    sourceNotice = null,
    previousTarget = null,
    nextTarget = null
)

/** What progress is recorded against for the episode currently on screen. */
internal data class ProgressSnapshot(
    val mediaId: String,
    val title: String,
    val cover: String?,
    val season: Int,
    val episode: Int,
    val kind: String
)

internal fun PlayerUiState.progressSnapshot(): ProgressSnapshot = ProgressSnapshot(
    mediaId = mediaId,
    title = title,
    cover = if (embedPlayback) poster else artworkUrl,
    season = season,
    episode = episode,
    kind = kind
)

class PlayerViewModel(
    private val api: MiruroApi,
    private val progress: ProgressStore,
    private val prefs: PlaybackPrefsStore,
    animeId: String,
    animeTitle: String,
    startEpisode: Int,
    /** A stream already resolved elsewhere (an embed page, say): nothing to look up. */
    direct: PlaybackRequest? = null,
    private val oneShows: OneShowsApi? = null
) : ViewModel() {
    private val _state =
        MutableStateFlow(initialState(animeId, animeTitle, startEpisode, direct))
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()
    private val _pickerState = MutableStateFlow<EpisodePickerState>(EpisodePickerState.Hidden)
    internal val pickerState: StateFlow<EpisodePickerState> = _pickerState.asStateFlow()

    private var cover: String? = null
    private val fallback = PlayerSourceFallback()
    private val progressTarget = ProgressTargetTracker()
    private var upNextCountdownJob: Job? = null
    private val upNextGate = UpNextPickerGate()
    private var currentSession: ResolutionSession? = null
    private var sessionJob: Job? = null
    private var currentResolveJob: Job? = null
    private var episodeGeneration = 0L
    private var preference: SourcePreferenceState? = null
    private var promotableSourceIds: Set<String> = emptySet()
    private var lastPreferred: SourceSelector? = null
    private var playbackResolver: PlaybackResolver? = null
    private var tvSeasons: List<SeasonInfo> = emptyList()
    private var tvEpisodes: Map<Int, List<MediaEpisode>> = emptyMap()
    private val tvLoadingSeasons = mutableSetOf<Int>()
    private var tvDetailLoading = false
    private var tvDetailError: String? = null
    private val tvSeasonErrors = mutableMapOf<Int, String>()
    private var tvNavSeason: Int? = null
    private var pickerSelectedSeason: Int? = null
    private var animeEpisodesLoading = false
    private var animeEpisodesError: String? = null

    init {
        if (direct == null) {
            viewModelScope.launch {
                runCatching { api.show(animeId) }.onSuccess { show ->
                    val fetched =
                        (
                            show.data.firstOrNull {
                                it.id == animeId
                            } ?: show.data.firstOrNull()
                            )?.coverUrl
                    cover = fetched
                    if (fetched != null) {
                        _state.update {
                            if (it.artworkUrl == null) it.copy(artworkUrl = fetched) else it
                        }
                        refreshPickerIfOpen()
                    }
                }
            }
            load(startEpisode)
        } else {
            currentSession = direct.session
            startRevisionCollector()
            direct.session?.let { observeSession(it, episodeGeneration) }
            if (_state.value.isTvEmbed) ensureTvNavigation(_state.value.season)
        }
    }

    override fun onCleared() {
        super.onCleared()
        // Leaving the player stops background resolution and tears down any hidden WebView.
        upNextCountdownJob?.cancel()
        sessionJob?.cancel()
        currentResolveJob?.cancel()
        currentSession?.cancel()
        playbackResolver?.cancelActive()
    }

    private fun startRevisionCollector() {
        viewModelScope.launch {
            ResolvedPlaybackCache.revision.collect {
                val current = _state.value
                if (!current.embedPlayback) return@collect
                val key = current.cacheKey ?: return@collect
                val tracks = ResolvedPlaybackCache.get(key)?.subtitles.orEmpty()
                if (tracks.isEmpty() || tracks == current.stream?.subtitles) return@collect
                _state.update { state ->
                    if (!state.embedPlayback || state.cacheKey != key) return@update state
                    state.copy(
                        options =
                            state.options.map { option ->
                                option.copy(stream = option.stream.copy(subtitles = tracks))
                            },
                        subtitleRevision = state.subtitleRevision + 1
                    )
                }
            }
        }
    }

    private fun observeSession(session: ResolutionSession, generation: Long) {
        sessionJob?.cancel()
        val key = _state.value.cacheKey ?: return
        sessionJob =
            viewModelScope.launch {
                session.state.collect { snapshot ->
                    if (generation != episodeGeneration) return@collect
                    val current = _state.value
                    if (currentSession !== session || current.cacheKey != key) return@collect
                    val tracks =
                        ResolvedPlaybackCache.get(key)?.subtitles
                            ?: current.stream?.subtitles.orEmpty()
                    _state.update { state ->
                        if (generation != episodeGeneration || state.cacheKey != key) {
                            return@update state
                        }
                        state.copy(
                            options =
                                appendEmbedOptions(state.options, snapshot.sources, tracks),
                            pendingSources = pendingSourceLabels(snapshot),
                            unavailableSources = unavailableSourceLabels(snapshot)
                        )
                    }
                    promotableSourceIds =
                        promotableSourceIds + snapshot.sources.map { it.sourceId }
                    checkAutoPromotion()
                }
            }
    }

    fun load(episode: Int) {
        cancelUpNextCountdown()
        fallback.reset()
        _state.update {
            it.copy(
                episode = episode,
                episodeTitle =
                    it.episodes.firstOrNull { item -> item.number == episode }?.displayTitle(),
                skipTimes = emptyList(),
                loading = true,
                error = null,
                options = emptyList(),
                pendingSources = emptyList(),
                unavailableSources = emptyList(),
                selected = 0,
                reopenRevision = 0,
                upNextSeconds = null,
                autoSelect = null
            )
        }
        refreshPickerIfOpen()

        val media = _state.value.mediaId
        val fetchEpisodes = _state.value.episodes.isEmpty() && !animeEpisodesLoading
        if (fetchEpisodes) {
            animeEpisodesLoading = true
            animeEpisodesError = null
        }
        viewModelScope.launch {
            if (fetchEpisodes) {
                fetchAnimeEpisodes(media)
            }

            val play = runCatching { api.play(media, episode) }
            val options =
                play.getOrNull()
                    ?.let { StreamPicker.options(it, prefs.trackPreference()) }
                    .orEmpty()

            // The episode list carries the skip markers; the play response does not.
            val skipTimes =
                parseSkipTimes(
                    _state.value.episodes
                        .firstOrNull { it.number == episode }
                        ?.skipTimes
                        .orEmpty()
                )

            android.util.Log.d(
                "MiruroPlayer",
                "load anime=$media ep=$episode ok=${play.isSuccess} options=${options.size} " +
                    "err=${play.exceptionOrNull()?.javaClass?.simpleName}:${play.exceptionOrNull()?.message}"
            )

            _state.update {
                it.copy(
                    options = options,
                    skipTimes = skipTimes,
                    selected = 0,
                    startPositionMs =
                        episodeStartPositionMs(progress.progressOf(media, episode)),
                    artworkUrl = cover,
                    loading = false,
                    error =
                        when {
                            options.isNotEmpty() -> null
                            play.exceptionOrNull() != null -> play.exceptionOrNull()?.message
                            else -> "No playable stream for this episode"
                        }
                )
            }
        }
    }

    private suspend fun fetchAnimeEpisodes(media: String) {
        try {
            val envelope = api.episodes(media)
            if (_state.value.mediaId == media) {
                animeEpisodesError = null
                val sorted = envelope.data.sortedBy { episode -> episode.episodeNumber }
                _state.update { state ->
                    state.copy(
                        episodes = sorted,
                        episodeTitle =
                            sorted.firstOrNull { it.number == state.episode }?.displayTitle()
                    )
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (_state.value.mediaId == media) {
                animeEpisodesError = error.message ?: error.javaClass.simpleName
            }
        } finally {
            animeEpisodesLoading = false
            val current = _state.value
            if (current.mediaId == media &&
                current.episodePickerMode() == EpisodePickerMode.ANIME
            ) {
                publishAnimePicker(current)
            }
        }
    }

    /** Switch provider/server. Keeps the current playback position when one is supplied. */
    fun select(index: Int, positionMs: Long? = null) {
        if (index !in _state.value.options.indices) return
        preference?.onManualSelection()
        fallback.reset()
        _state.update { it.copy(autoSelect = null) }
        selectOption(index, positionMs)
    }

    private fun selectOption(index: Int, positionMs: Long?) {
        if (index !in _state.value.options.indices) return
        _state.update {
            it.copy(
                selected = index,
                startPositionMs = positionMs ?: it.startPositionMs,
                error = null
            )
        }
    }

    /**
     * Called when ExoPlayer reports a fatal playback error: try the next option that has not
     * failed yet, cycling once. Returns false when every option has failed.
     */
    fun nextOptionOnFailure(positionMs: Long? = null): Boolean {
        val state = _state.value
        val next = fallback.afterFailure(state.options, state.selected) ?: return false
        android.util.Log.w("MiruroPlayer", "falling back to option $next of ${state.options.size}")
        selectOption(next, positionMs)
        return true
    }

    /** Re-open the current source at the current position after an explicit retry. */
    fun retryCurrent(positionMs: Long? = null) {
        val state = _state.value
        if (state.options.getOrNull(state.selected) == null) return
        fallback.reset()
        _state.update {
            it.copy(
                startPositionMs = positionMs ?: it.startPositionMs,
                reopenRevision = it.reopenRevision + 1,
                error = null
            )
        }
    }

    /** Completes an auto switch requested by the late preferred source. */
    fun autoSelect(index: Int, positionMs: Long?) {
        val state = _state.value
        if (state.autoSelect != index || index !in state.options.indices) return
        fallback.reset()
        _state.update { current ->
            if (current.autoSelect != index || index !in current.options.indices) {
                current
            } else {
                current.withAutoSelection(index, positionMs)
            }
        }
    }

    fun clearSourceNotice() {
        _state.update { if (it.sourceNotice == null) it else it.copy(sourceNotice = null) }
    }

    private fun checkAutoPromotion() {
        val pending = preference ?: return
        val state = _state.value
        if (state.autoSelect != null || state.options.isEmpty()) return
        val index =
            pending.decide(state.options, state.selected, promotableSourceIds) ?: return
        _state.update { current ->
            if (current.autoSelect != null || index !in current.options.indices) {
                current
            } else {
                current.copy(autoSelect = index)
            }
        }
    }

    /** Records the episode identity the controller actually opened; loading targets do not move it. */
    fun notePlaybackOpened(state: PlayerUiState) {
        if (progressTarget.onOpened(state)) {
            promoteOpenedEpisode(progress, state.progressSnapshot())
        }
    }

    fun saveProgress(positionMs: Long, durationMs: Long) {
        val target = progressTarget.current ?: return
        recordProgress(target, positionMs, durationMs)
    }

    private fun recordProgress(snapshot: ProgressSnapshot, positionMs: Long, durationMs: Long) {
        val saved = progressSaveFor(positionMs, durationMs) ?: return
        val title =
            if (snapshot.kind == MediaKind.ANIME.name) {
                snapshot.title.ifBlank { "Episode" }
            } else {
                snapshot.title
            }
        progress.record(
            animeId = snapshot.mediaId,
            title = title,
            cover = snapshot.cover,
            episode = snapshot.episode,
            positionMs = saved.positionMs,
            durationMs = saved.durationMs,
            season = snapshot.season,
            kind = snapshot.kind
        )
    }

    /** Plays the next episode in place, saving progress for the outgoing one first. */
    fun playNext(context: Context, positionMs: Long, durationMs: Long) {
        val current = _state.value
        if (upNextGate.isOpen || !current.canTransitionEpisode()) return
        cancelUpNextCountdown()
        if (current.isTvEmbed) {
            val target = current.nextTarget ?: return
            switchTvEpisode(context, target, positionMs, durationMs)
        } else {
            recordProgress(current.progressSnapshot(), positionMs, durationMs)
            nextEpisode()?.let(::load)
        }
    }

    /** Plays the previous episode in place, saving progress for the outgoing one first. */
    fun playPrevious(context: Context, positionMs: Long, durationMs: Long) {
        val current = _state.value
        if (upNextGate.isOpen || !current.canTransitionEpisode()) return
        cancelUpNextCountdown()
        if (current.isTvEmbed) {
            val target = current.previousTarget ?: return
            switchTvEpisode(context, target, positionMs, durationMs)
        } else {
            recordProgress(current.progressSnapshot(), positionMs, durationMs)
            previousEpisode()?.let(::load)
        }
    }

    fun hasNextEpisode(): Boolean = _state.value.hasNextPlaybackEpisode()

    fun hasPreviousEpisode(): Boolean = _state.value.hasPreviousPlaybackEpisode()

    /** Starts the up-next countdown once when playback ends; never during loading/failure. */
    fun startUpNextCountdown() {
        if (upNextGate.deferIfOpen(_state.value)) return
        startUpNextCountdownNow()
    }

    private fun startUpNextCountdownNow() {
        _state.update { it.startingUpNextCountdown() }
        val started = _state.value.upNextSeconds ?: return
        if (started <= 0 || upNextCountdownJob?.isActive == true) return
        upNextCountdownJob =
            viewModelScope.launch {
                while (true) {
                    val remaining = _state.value.upNextSeconds ?: return@launch
                    if (remaining <= 0) return@launch
                    delay(UP_NEXT_TICK_MILLIS)
                    if (_state.value.upNextSeconds != remaining) return@launch
                    _state.update { it.advancingUpNext(remaining) }
                }
            }
    }

    fun cancelUpNextCountdown() {
        upNextCountdownJob?.cancel()
        upNextCountdownJob = null
        _state.update { it.cancellingUpNextCountdown() }
    }

    /** Opens the episode sheet: cancel auto-next and prepare the current title's list. */
    fun onEpisodePickerOpened() {
        upNextGate.onEpisodesOpened(hasActiveCountdown = _state.value.upNextSeconds != null)
        cancelUpNextCountdown()
        val current = _state.value
        when (current.episodePickerMode()) {
            EpisodePickerMode.TV -> openTvPicker(current)
            EpisodePickerMode.ANIME -> publishAnimePicker(current)
            null -> _pickerState.value = EpisodePickerState.Hidden
        }
    }

    /** Closes the episode sheet and resumes a deferred countdown only without a selection. */
    fun onEpisodePickerClosed() {
        if (upNextGate.onEpisodesClosed()) {
            startUpNextCountdownNow()
        }
    }

    /** Switches the TV picker to [season], loading its episodes on demand when not cached. */
    fun selectTvPickerSeason(season: Int) {
        val current = _state.value
        if (!current.isTvEmbed) return
        pickerSelectedSeason = season
        val cached = tvEpisodes[season]
        val watched =
            watchedByEpisode(progress, MediaKind.TV, current.mediaId, season, cached.orEmpty())
        val base =
            _pickerState.value as? EpisodePickerState.Tv
                ?: EpisodePickerState.Tv(seasons = tvSeasons, selectedSeason = season)
        _pickerState.value =
            base.selectingSeason(
                season = season,
                cachedEpisodes = cached,
                watched = watched,
                currentSeason = current.season,
                currentEpisode = current.episode
            )
        if (cached == null && season !in tvLoadingSeasons) {
            val shows = oneShows
            if (shows != null) {
                requestLoadTvSeason(shows, current.mediaId, season)
            } else {
                _pickerState.value =
                    (_pickerState.value as? EpisodePickerState.Tv)
                        ?.copy(
                            episodesLoading = false,
                            episodesError = "Episode list unavailable"
                        ) ?: _pickerState.value
            }
        }
    }

    /** Retries the failed TV season/detail fetch or Anime episode list fetch. */
    fun retryEpisodePicker() {
        val current = _state.value
        when (current.episodePickerMode()) {
            EpisodePickerMode.TV -> retryTvPicker(current)
            EpisodePickerMode.ANIME -> retryAnimeEpisodes(current)
            null -> Unit
        }
    }

    private fun openTvPicker(current: PlayerUiState) {
        val selected = defaultPickerSeason(tvSeasons, current.season)
        pickerSelectedSeason = selected
        val shows = oneShows
        if (shows != null) {
            if (tvSeasons.isEmpty() && tvDetailError == null) {
                requestTvDetail(shows, current.mediaId)
            }
            if (
                selected !in tvEpisodes &&
                selected !in tvLoadingSeasons &&
                tvSeasonErrors[selected] == null
            ) {
                requestLoadTvSeason(shows, current.mediaId, selected)
            }
        } else if (tvSeasons.isEmpty() && tvDetailError == null) {
            tvDetailError = "Episode list unavailable"
        }
        publishTvPicker()
    }

    private fun retryTvPicker(current: PlayerUiState) {
        val selected = pickerSelectedSeason ?: defaultPickerSeason(tvSeasons, current.season)
        pickerSelectedSeason = selected
        tvDetailError = null
        tvSeasonErrors.remove(selected)
        val shows = oneShows
        if (shows != null) {
            if (tvSeasons.isEmpty()) requestTvDetail(shows, current.mediaId)
            requestLoadTvSeason(shows, current.mediaId, selected)
        } else if (tvSeasons.isEmpty()) {
            tvDetailError = "Episode list unavailable"
        }
        publishTvPicker()
    }

    private fun retryAnimeEpisodes(current: PlayerUiState) {
        if (current.episodes.isNotEmpty() || animeEpisodesLoading) {
            publishAnimePicker(current)
            return
        }
        animeEpisodesLoading = true
        animeEpisodesError = null
        publishAnimePicker(current)
        viewModelScope.launch { fetchAnimeEpisodes(current.mediaId) }
    }

    private fun publishTvPicker() {
        val current = _state.value
        if (!current.isTvEmbed) return
        val selected =
            normalizePickerSeason(
                selectedSeason = pickerSelectedSeason ?: return,
                seasons = tvSeasons,
                currentSeason = current.season
            )
        pickerSelectedSeason = selected
        val episodes = tvEpisodes[selected]
        val watched =
            watchedByEpisode(progress, MediaKind.TV, current.mediaId, selected, episodes.orEmpty())
        val seasonsLoading = tvSeasons.isEmpty() && tvDetailLoading
        val episodesLoading =
            selected in tvLoadingSeasons || (episodes == null && seasonsLoading)
        _pickerState.value =
            tvPickerState(
                seasons = tvSeasons,
                selectedSeason = selected,
                episodes = episodes,
                watched = watched,
                currentSeason = current.season,
                currentEpisode = current.episode,
                seasonsLoading = seasonsLoading,
                episodesLoading = episodesLoading,
                seasonsError = if (tvSeasons.isEmpty()) tvDetailError else null,
                episodesError = if (!episodesLoading) tvSeasonErrors[selected] else null
            )
    }

    private fun publishAnimePicker(current: PlayerUiState) {
        val watched =
            current.episodes
                .mapNotNull { episode ->
                    progress.progressOf(current.mediaId, episode.number)?.let {
                        episode.number to it
                    }
                }
                .toMap()
        val empty = current.episodes.isEmpty()
        _pickerState.value =
            EpisodePickerState.Anime(
                items =
                    animePickerItems(
                        episodes = current.episodes,
                        currentEpisode = current.episode,
                        watched = watched,
                        fallbackArtworkUrl = current.artworkUrl
                    ),
                loading = empty && animeEpisodesLoading,
                error = if (empty && !animeEpisodesLoading) animeEpisodesError else null
            )
    }

    private fun refreshPickerIfOpen() {
        if (!upNextGate.isOpen) return
        val current = _state.value
        when (current.episodePickerMode()) {
            EpisodePickerMode.TV -> publishTvPicker()
            EpisodePickerMode.ANIME -> publishAnimePicker(current)
            null -> Unit
        }
    }

    /**
     * Plays a picker target in place. Returns false while loading/streamless, for movies, or
     * when the target is not in the loaded data; the current episode returns true without
     * restarting playback.
     */
    fun selectEpisode(
        context: Context,
        season: Int,
        episode: Int,
        positionMs: Long,
        durationMs: Long
    ): Boolean {
        val current = _state.value
        val mode = current.episodePickerMode() ?: return false
        val targetSeason = if (mode == EpisodePickerMode.TV) season else current.season
        val exists =
            when (mode) {
                EpisodePickerMode.TV -> tvEpisodeExists(tvEpisodes, targetSeason, episode)

                EpisodePickerMode.ANIME ->
                    animeEpisodeSelectable(current.episodes, episode)
            }
        return when (
            episodeSelectionOutcome(
                state = current,
                season = targetSeason,
                episode = episode,
                exists = exists
            )
        ) {
            EpisodeSelectionOutcome.IGNORED -> false

            EpisodeSelectionOutcome.CURRENT -> {
                upNextGate.onEpisodeSelected()
                true
            }

            EpisodeSelectionOutcome.SWITCH -> {
                upNextGate.onEpisodeSelected()
                cancelUpNextCountdown()
                when (mode) {
                    EpisodePickerMode.TV ->
                        switchTvEpisode(
                            context,
                            EpisodeTarget(targetSeason, episode),
                            positionMs,
                            durationMs
                        )

                    EpisodePickerMode.ANIME -> {
                        recordProgress(current.progressSnapshot(), positionMs, durationMs)
                        load(episode)
                    }
                }
                true
            }
        }
    }

    /** One-shot Play now / zero-tick action: claim the countdown, then play the next episode. */
    fun playUpNextNow(context: Context, positionMs: Long, durationMs: Long) {
        if (upNextGate.isOpen) return
        var claimed = false
        _state.update { state ->
            val claim = state.claimUpNextAction(pickerOpen = upNextGate.isOpen)
            claimed = claim.claimed
            claim.state
        }
        if (!claimed) return
        upNextCountdownJob?.cancel()
        upNextCountdownJob = null
        playNext(context, positionMs, durationMs)
    }

    /** Retry a failed embed resolution for the episode currently on screen. */
    fun retryEmbedResolution(context: Context) {
        val current = _state.value
        if (!current.embedPlayback) {
            load(current.episode)
            return
        }
        cancelResolution()
        fallback.reset()
        val generation = ++episodeGeneration
        val selector = lastPreferred
        preference = SourcePreferenceState(selector)
        promotableSourceIds = emptySet()
        _state.update { state ->
            state.copy(
                options = emptyList(),
                pendingSources = emptyList(),
                unavailableSources = emptyList(),
                selected = 0,
                loading = true,
                error = null,
                reopenRevision = 0,
                subtitleRevision = 0,
                autoSelect = null,
                upNextSeconds = null
            )
        }
        resolveTvEpisode(
            context = context,
            season = current.season,
            episode = current.episode,
            startMs = current.startPositionMs,
            selector = selector,
            generation = generation
        )
    }

    private fun switchTvEpisode(
        context: Context,
        target: EpisodeTarget,
        positionMs: Long,
        durationMs: Long
    ) {
        val outgoing = _state.value
        if (!outgoing.isTvEmbed || !outgoing.canTransitionEpisode()) return
        recordProgress(outgoing.progressSnapshot(), positionMs, durationMs)
        val selector = outgoing.stream?.let { SourceSelector.from(it) }
        cancelResolution()
        fallback.reset()
        val media = outgoing.mediaId
        val startMs =
            episodeStartPositionMs(
                progress.progressOf(MediaKind.TV.name, media, target.season, target.episode)
            )
        val generation = ++episodeGeneration
        preference = SourcePreferenceState(selector)
        promotableSourceIds = emptySet()
        lastPreferred = selector
        _state.update { current ->
            if (current.mediaId != media || !current.isTvEmbed) {
                current
            } else {
                current.forEpisode(
                    target = target,
                    caption = episodeCaption(current.kind, target.season, target.episode),
                    startMs = startMs
                )
            }
        }
        refreshTvTargets()
        ensureTvNavigation(target.season)
        refreshPickerIfOpen()
        resolveTvEpisode(context, target.season, target.episode, startMs, selector, generation)
    }

    private fun resolveTvEpisode(
        context: Context,
        season: Int,
        episode: Int,
        startMs: Long,
        selector: SourceSelector?,
        generation: Long
    ) {
        val activeResolver = resolver()
        if (activeResolver == null) {
            failTvResolution("Playback resolver unavailable", generation)
            return
        }
        currentResolveJob =
            activeResolver.resolve(
                context = context,
                season = season,
                episode = episode,
                startMs = startMs,
                preferred = selector,
                onPublish = { result -> onTvResolved(result, generation) },
                onFailure = { message -> failTvResolution(message, generation) }
            )
    }

    private fun resolver(): PlaybackResolver? {
        playbackResolver?.let { return it }
        val shows = oneShows ?: return null
        val current = _state.value
        if (!current.embedPlayback) return null
        val mediaKind =
            runCatching { MediaKind.valueOf(current.kind.uppercase()) }.getOrNull() ?: return null
        return PlaybackResolver(
            scope = viewModelScope,
            api = shows,
            mediaId = current.mediaId,
            kind = mediaKind
        )
            .also { playbackResolver = it }
    }

    private fun onTvResolved(result: ResolvedPlayback, generation: Long) {
        if (generation != episodeGeneration) return
        val current = _state.value
        if (!current.embedPlayback || current.cacheKey != result.key) return
        val primary = result.stream ?: return
        val subtitles =
            ResolvedPlaybackCache.get(result.key)?.subtitles?.takeIf { it.isNotEmpty() }
                ?: result.subtitles
        val request =
            PlaybackRequest(
                stream = primary,
                title = current.title,
                caption = result.caption,
                mediaId = current.mediaId,
                kind = current.kind,
                poster = current.poster,
                season = result.season,
                episode = result.episode,
                startMs = result.startMs,
                sources = result.sources,
                alternates = result.untried,
                session = result.session,
                subtitles = subtitles
            )
        val options = initialEmbedOptions(request)
        currentSession = result.session
        promotableSourceIds = result.healthySourceIds
        _state.update { state ->
            if (generation != episodeGeneration || state.cacheKey != result.key) {
                return@update state
            }
            state.copy(
                options = options,
                pendingSources =
                    result.session?.state?.value?.let(::pendingSourceLabels).orEmpty(),
                unavailableSources =
                    result.session?.state?.value?.let(::unavailableSourceLabels).orEmpty(),
                selected = 0,
                startPositionMs = result.startMs,
                caption = result.caption,
                episodeTitle =
                    tvEpisodes[result.season]
                        ?.firstOrNull { it.number == result.episode }
                        ?.title
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() },
                season = result.season,
                episode = result.episode,
                loading = false,
                error = null,
                reopenRevision = 0,
                subtitleRevision = 0,
                autoSelect = null
            )
        }
        result.session?.let { observeSession(it, generation) }
        checkAutoPromotion()
    }

    private fun failTvResolution(message: String, generation: Long) {
        if (generation != episodeGeneration) return
        sessionJob?.cancel()
        sessionJob = null
        currentSession = null
        _state.update { state ->
            state.copy(
                loading = false,
                error = message,
                options = emptyList(),
                pendingSources = emptyList(),
                unavailableSources = emptyList(),
                selected = 0,
                autoSelect = null,
                upNextSeconds = null
            )
        }
    }

    private fun cancelResolution() {
        sessionJob?.cancel()
        sessionJob = null
        currentResolveJob?.cancel()
        currentResolveJob = null
        currentSession?.cancel()
        currentSession = null
        playbackResolver?.cancelActive()
    }

    private fun ensureTvNavigation(season: Int) {
        val current = _state.value
        if (!current.isTvEmbed) return
        tvNavSeason = season
        val shows = oneShows
        if (shows == null) {
            refreshTvTargets()
            return
        }
        requestTvDetail(shows, current.mediaId)
        requestTvNavigationSeasons(shows, current.mediaId, season)
        refreshTvTargets()
    }

    private fun requestTvNavigationSeasons(shows: OneShowsApi, media: String, season: Int) {
        val adjacent =
            if (tvSeasons.isEmpty()) emptyList() else adjacentSeasonNumbers(tvSeasons, season)
        (listOf(season) + adjacent)
            .distinct()
            .forEach { requestLoadTvSeason(shows, media, it) }
    }

    private fun requestTvDetail(shows: OneShowsApi, media: String) {
        if (tvSeasons.isNotEmpty() || tvDetailLoading) return
        tvDetailLoading = true
        tvDetailError = null
        publishTvPicker()
        viewModelScope.launch {
            try {
                val detail = shows.detail(media, MediaKind.TV)
                if (_state.value.mediaId == media) {
                    tvSeasons = detail.seasons
                    tvDetailError = null
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (_state.value.mediaId == media) {
                    tvDetailError = error.message ?: error.javaClass.simpleName
                }
            } finally {
                tvDetailLoading = false
                if (_state.value.mediaId == media) {
                    tvNavSeason?.let {
                        requestTvNavigationSeasons(shows, media, it)
                        refreshTvTargets()
                    }
                    pickerSelectedSeason?.let { selected ->
                        val normalized =
                            normalizePickerSeason(
                                selectedSeason = selected,
                                seasons = tvSeasons,
                                currentSeason = _state.value.season
                            )
                        pickerSelectedSeason = normalized
                        requestLoadTvSeason(shows, media, normalized)
                    }
                    publishTvPicker()
                }
            }
        }
    }

    private fun requestLoadTvSeason(shows: OneShowsApi, media: String, season: Int) {
        if (season in tvEpisodes || season in tvLoadingSeasons) return
        tvLoadingSeasons += season
        tvSeasonErrors.remove(season)
        publishTvPicker()
        viewModelScope.launch { fetchTvSeason(shows, media, season) }
    }

    private suspend fun fetchTvSeason(shows: OneShowsApi, media: String, season: Int) {
        try {
            val episodes = shows.season(media, season).sortedBy { it.number }
            if (_state.value.mediaId == media) {
                tvEpisodes = tvEpisodes + (season to episodes)
                tvSeasonErrors.remove(season)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (_state.value.mediaId == media) {
                tvSeasonErrors[season] = error.message ?: error.javaClass.simpleName
            }
        } finally {
            tvLoadingSeasons -= season
            if (_state.value.mediaId == media) {
                refreshTvTargets()
                publishTvPicker()
            }
        }
    }

    private fun adjacentSeasonNumbers(seasons: List<SeasonInfo>, season: Int): List<Int> = listOf(
        adjacentSeasonNumber(seasons, season, EpisodeDirection.PREVIOUS),
        adjacentSeasonNumber(seasons, season, EpisodeDirection.NEXT)
    )
        .filterNotNull()
        .distinct()

    private fun refreshTvTargets() {
        _state.update { current ->
            if (!current.isTvEmbed) return@update current
            val previous =
                tvEpisodeNeighbor(
                    tvSeasons,
                    tvEpisodes,
                    current.season,
                    current.episode,
                    EpisodeDirection.PREVIOUS
                )
            val next =
                tvEpisodeNeighbor(
                    tvSeasons,
                    tvEpisodes,
                    current.season,
                    current.episode,
                    EpisodeDirection.NEXT
                )
            val loaded = tvEpisodes[current.season]
            val episodeTitle =
                if (loaded != null) {
                    loaded
                        .firstOrNull { it.number == current.episode }
                        ?.title
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                } else {
                    current.episodeTitle
                }
            if (
                current.previousTarget == previous &&
                current.nextTarget == next &&
                current.episodeTitle == episodeTitle
            ) {
                current
            } else {
                current.copy(
                    previousTarget = previous,
                    nextTarget = next,
                    episodeTitle = episodeTitle
                )
            }
        }
    }

    val nextEpisode: () -> Int? = {
        val state = _state.value
        nextEpisodeNumber(state.episodes, state.episode)
    }

    val previousEpisode: () -> Int? = {
        val state = _state.value
        previousEpisodeNumber(state.episodes, state.episode)
    }

    private companion object {
        fun initialState(
            animeId: String,
            animeTitle: String,
            startEpisode: Int,
            direct: PlaybackRequest?
        ): PlayerUiState {
            if (direct == null) {
                return PlayerUiState(
                    episode = startEpisode,
                    season = 0,
                    kind = MediaKind.ANIME.name,
                    mediaId = animeId,
                    title = animeTitle,
                    caption = null,
                    poster = null,
                    embedPlayback = false,
                    loading = true
                )
            }
            val kind = mediaKindNameOf(direct.kind)
            return PlayerUiState(
                episode = direct.episode,
                season = direct.season,
                kind = kind,
                mediaId = direct.mediaId,
                title = direct.title,
                caption =
                    direct.caption.ifBlank {
                        episodeCaption(kind, direct.season, direct.episode)
                    },
                poster = direct.poster,
                artworkUrl = direct.poster,
                embedPlayback = true,
                options = initialEmbedOptions(direct),
                pendingSources =
                    direct.session?.state?.value?.let(::pendingSourceLabels).orEmpty(),
                unavailableSources =
                    direct.session?.state?.value?.let(::unavailableSourceLabels).orEmpty(),
                startPositionMs = direct.startMs,
                loading = false
            )
        }
    }
}
