package cx.miruro.app.ui.player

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
import cx.miruro.app.data.embed.PlaybackRequest
import cx.miruro.app.data.embed.ResolvedPlaybackCache
import cx.miruro.app.data.embed.appendEmbedOptions
import cx.miruro.app.data.embed.initialEmbedOptions
import cx.miruro.app.data.embed.pendingSourceLabels
import cx.miruro.app.data.embed.unavailableSourceLabels
import cx.miruro.app.data.parseSkipTimes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlayerUiState(
    val episode: Int = 1,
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
    val loading: Boolean = true,
    val error: String? = null
) {
    val stream: ResolvedStream? get() = options.getOrNull(selected)?.stream
}

class PlayerViewModel(
    private val api: MiruroApi,
    private val progress: ProgressStore,
    private val prefs: PlaybackPrefsStore,
    private val animeId: String,
    private val animeTitle: String,
    startEpisode: Int,
    /** A stream already resolved elsewhere (an embed page, say): nothing to look up. */
    private val direct: PlaybackRequest? = null
) : ViewModel() {
    private val _state =
        MutableStateFlow(
            direct?.let { request ->
                PlayerUiState(
                    episode = request.episode,
                    options = initialEmbedOptions(request),
                    pendingSources =
                        request.session?.state?.value?.let(::pendingSourceLabels).orEmpty(),
                    unavailableSources =
                        request.session?.state?.value?.let(::unavailableSourceLabels).orEmpty(),
                    startPositionMs = request.startMs,
                    loading = false
                )
            }
                ?: PlayerUiState(episode = startEpisode)
        )
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var cover: String? = null

    init {
        if (direct == null) {
            viewModelScope.launch {
                runCatching { api.show(animeId) }.onSuccess { show ->
                    cover =
                        (
                            show.data.firstOrNull {
                                it.id == animeId
                            } ?: show.data.firstOrNull()
                            )?.coverUrl
                }
            }
            load(startEpisode)
        } else {
            viewModelScope.launch {
                ResolvedPlaybackCache.revision.collect {
                    val tracks = ResolvedPlaybackCache.get(direct.cacheKey)?.subtitles.orEmpty()
                    if (tracks.isEmpty()) return@collect
                    if (tracks == _state.value.stream?.subtitles) return@collect
                    _state.update { current ->
                        current.copy(
                            options =
                                current.options.map { option ->
                                    option.copy(stream = option.stream.copy(subtitles = tracks))
                                },
                            subtitleRevision = current.subtitleRevision + 1
                        )
                    }
                }
            }
            direct.session?.let { session ->
                viewModelScope.launch {
                    session.state.collect { snapshot ->
                        val tracks =
                            ResolvedPlaybackCache.get(direct.cacheKey)?.subtitles
                                ?: direct.subtitles
                        _state.update { current ->
                            current.copy(
                                options =
                                    appendEmbedOptions(current.options, snapshot.sources, tracks),
                                pendingSources = pendingSourceLabels(snapshot),
                                unavailableSources = unavailableSourceLabels(snapshot)
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        // Leaving the player stops background resolution and tears down any hidden WebView.
        direct?.session?.cancel()
    }

    fun load(episode: Int) {
        _state.update {
            it.copy(
                episode = episode,
                skipTimes = emptyList(),
                loading = true,
                error = null,
                options = emptyList(),
                pendingSources = emptyList(),
                unavailableSources = emptyList(),
                selected = 0
            )
        }

        viewModelScope.launch {
            if (_state.value.episodes.isEmpty()) {
                runCatching { api.episodes(animeId) }.onSuccess { envelope ->
                    _state.update {
                        it.copy(episodes = envelope.data.sortedBy { e -> e.episodeNumber })
                    }
                }
            }

            val play = runCatching { api.play(animeId, episode) }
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
                "load anime=$animeId ep=$episode ok=${play.isSuccess} options=${options.size} " +
                    "err=${play.exceptionOrNull()?.javaClass?.simpleName}:${play.exceptionOrNull()?.message}"
            )

            _state.update {
                it.copy(
                    options = options,
                    skipTimes = skipTimes,
                    selected = 0,
                    startPositionMs = progress.positionOf(animeId, episode),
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

    /** Switch provider/server. Keeps the current playback position when one is supplied. */
    fun select(index: Int, positionMs: Long? = null) {
        if (index !in _state.value.options.indices) return
        _state.update {
            it.copy(
                selected = index,
                startPositionMs = positionMs ?: it.startPositionMs,
                error = null
            )
        }
    }

    /** Called when ExoPlayer reports an error: hop to the next source, if any. */
    fun nextOptionOnFailure(): Boolean {
        val state = _state.value
        val next = state.selected + 1
        if (next > state.options.lastIndex) return false
        android.util.Log.w("MiruroPlayer", "falling back to option $next of ${state.options.size}")
        select(next)
        return true
    }

    fun saveProgress(positionMs: Long, durationMs: Long) {
        if (positionMs <= 0L || durationMs <= 0L) return

        if (direct != null) {
            viewModelScope.launch {
                progress.record(
                    animeId = direct.mediaId,
                    title = direct.title,
                    cover = direct.poster,
                    episode = direct.episode,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    season = direct.season,
                    kind = direct.kind
                )
            }
            return
        }

        viewModelScope.launch {
            progress.record(
                animeId = animeId,
                title = animeTitle.ifBlank { "Episode" },
                cover = cover,
                episode = _state.value.episode,
                positionMs = positionMs,
                durationMs = durationMs
            )
        }
    }

    val nextEpisode: () -> Int? = {
        val episodes = _state.value.episodes
        val current = _state.value.episode
        episodes.firstOrNull { it.number > current }?.number
    }

    val previousEpisode: () -> Int? = {
        val episodes = _state.value.episodes
        val current = _state.value.episode
        _state.value.episodes
            .lastOrNull { it.number < current }
            ?.number
    }
}
