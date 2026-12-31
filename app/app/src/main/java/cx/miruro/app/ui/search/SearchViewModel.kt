package cx.miruro.app.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cx.miruro.app.data.Anime
import cx.miruro.app.data.MiruroApi
import cx.miruro.app.data.oneshows.MediaCard
import cx.miruro.app.data.oneshows.OneShowsApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

enum class SearchFilter { All, Anime, TV, Movies }

sealed interface SearchResult {
    val key: String

    data class AnimeResult(val anime: Anime) : SearchResult {
        override val key: String get() = "anime:${anime.id}"
    }

    data class MediaResult(val card: MediaCard) : SearchResult {
        override val key: String get() = "media:${card.kind}:${card.id}"
    }
}

data class SearchUiState(
    val query: String = "",
    val filter: SearchFilter = SearchFilter.All,
    val anime: List<Anime> = emptyList(),
    val media: List<MediaCard> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null
)

class SearchViewModel(private val api: MiruroApi, private val oneShows: OneShowsApi) : ViewModel() {

    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var loadJob: Job? = null

    /** Typing is debounced; a blank query clears the screen without a request. */
    fun onQueryChange(value: String) {
        if (value == _state.value.query) return
        searchJob?.cancel()
        loadJob?.cancel()

        if (value.isBlank()) {
            _state.update {
                it.copy(
                    query = value,
                    anime = emptyList(),
                    media = emptyList(),
                    loading = false,
                    error = null
                )
            }
            return
        }

        _state.update {
            it.copy(
                query = value,
                anime = emptyList(),
                media = emptyList(),
                loading = true,
                error = null
            )
        }
        searchJob =
            viewModelScope.launch {
                delay(SEARCH_DEBOUNCE_MILLIS)
                load()
            }
    }

    fun onFilterChange(filter: SearchFilter) {
        _state.update { it.copy(filter = filter) }
    }

    fun retry() {
        if (_state.value.query.isBlank()) return
        load()
    }

    private fun load() {
        val query = _state.value.query.trim()
        if (query.isEmpty()) return

        loadJob?.cancel()
        _state.update { it.copy(loading = true, error = null) }

        loadJob =
            viewModelScope.launch {
                runCatching { fetch(query) }
                    .onSuccess { payload ->
                        _state.update {
                            it.copy(
                                anime = payload.anime,
                                media = payload.media,
                                loading = false,
                                error = null
                            )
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

    /** Queries both catalogues; one failing source still shows the other's hits. */
    private suspend fun fetch(query: String): Payload = supervisorScope {
        val animeDeferred = async { api.catalog(limit = PAGE_SIZE, q = query) }
        val mediaDeferred = async { oneShows.search(query) }

        val animeResult = runCatching { animeDeferred.await() }
        val mediaResult = runCatching { mediaDeferred.await() }
        animeResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        mediaResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }

        val animeError = animeResult.exceptionOrNull()
        val mediaError = mediaResult.exceptionOrNull()
        if (animeError != null && mediaError != null) throw animeError

        Payload(
            anime = animeResult.getOrNull()?.data.orEmpty(),
            media = mediaResult.getOrNull().orEmpty()
        )
    }

    private data class Payload(val anime: List<Anime>, val media: List<MediaCard>)

    private companion object {
        const val SEARCH_DEBOUNCE_MILLIS = 400L
        const val PAGE_SIZE = 15
    }
}
