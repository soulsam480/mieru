package cx.miruro.app.ui.media

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cx.miruro.app.data.oneshows.MediaCard
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.OneShowsApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

data class ShowsUiState(
    val items: List<MediaCard> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    /** Genres selected in the browse sheet; empty means no client-side filter. */
    val genres: Set<String> = emptySet()
)

class ShowsViewModel(private val api: OneShowsApi, private val kind: MediaKind) : ViewModel() {

    private val _state = MutableStateFlow(ShowsUiState())
    val state: StateFlow<ShowsUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var filterJob: Job? = null

    /** Unfiltered cards for the current feed. */
    private var loaded: List<MediaCard> = emptyList()

    /** Card id to detail genres; a failed lookup caches an empty list so it is not retried. */
    private val genresById = mutableMapOf<String, List<String>>()

    init {
        load()
    }

    fun retry() = load()

    fun onGenresChange(genres: Set<String>) {
        if (_state.value.genres == genres) return
        _state.update { it.copy(genres = genres) }
        applyGenreFilter(loaded)
    }

    private fun load() {
        loadJob?.cancel()
        filterJob?.cancel()
        _state.update { it.copy(loading = true, error = null) }

        loadJob =
            viewModelScope.launch {
                runCatching { api.trending(kind) }
                    .onSuccess { items ->
                        loaded = items
                        _state.update { it.copy(items = items, loading = false, error = null) }
                        applyGenreFilter(items)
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

    /**
     * OneShows has no genre filter, so a selection resolves each loaded card's detail once (cached
     * per id, four requests at a time) and filters client-side. The unfiltered list stays on
     * screen until every loaded card is resolved.
     */
    private fun applyGenreFilter(items: List<MediaCard>) {
        filterJob?.cancel()
        val selected = _state.value.genres
        if (selected.isEmpty() || items.isEmpty()) {
            _state.update { it.copy(items = items) }
            return
        }

        val missing = items.filter { it.id !in genresById }
        if (missing.isEmpty()) {
            _state.update { it.copy(items = filterByGenre(items, selected)) }
            return
        }

        _state.update { it.copy(items = items) }
        filterJob =
            viewModelScope.launch {
                val permits = Semaphore(GENRE_CONCURRENCY)
                coroutineScope {
                    for (card in missing) {
                        launch {
                            val genres =
                                permits.withPermit {
                                    runCatching { api.detail(card.id, kind).genres }
                                        .getOrElse { error ->
                                            if (error is CancellationException) throw error
                                            null
                                        }
                                }
                            genresById[card.id] = genres.orEmpty()
                        }
                    }
                }
                if (_state.value.genres == selected && loaded === items) {
                    _state.update { it.copy(items = filterByGenre(items, selected)) }
                }
            }
    }

    private fun filterByGenre(items: List<MediaCard>, selected: Set<String>): List<MediaCard> =
        items.filter { card -> genresMatch(genresById[card.id].orEmpty(), selected) }

    private companion object {
        const val GENRE_CONCURRENCY = 4
    }
}
