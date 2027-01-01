package cx.miruro.app.ui.media

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cx.miruro.app.data.ContinueItem
import cx.miruro.app.data.ProgressStore
import cx.miruro.app.data.oneshows.MediaCard
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.data.oneshows.MediaPage
import cx.miruro.app.data.oneshows.MediaSort
import cx.miruro.app.data.oneshows.OneShowsApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ShowsUiState(
    val items: List<MediaCard> = emptyList(),
    val genres: Set<String> = emptySet(),
    val sort: String = MediaSort.LATEST,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val hasMore: Boolean = false,
    val forYouAvailable: Boolean = false
)

class ShowsViewModel(
    private val api: OneShowsApi,
    private val kind: MediaKind,
    private val progress: ProgressStore
) : ViewModel() {

    private val _state = MutableStateFlow(ShowsUiState())
    val state: StateFlow<ShowsUiState> = _state.asStateFlow()

    private var currentPage = 1
    private var loadJob: Job? = null
    private var activeSeeds: List<ContinueItem> = emptyList()
    private var activeSeedKey: String? = null
    private var seenSuggestionKeys: Set<String> = emptySet()

    init {
        val hasHistory = progress.recentlyWatched(kind.name, 1).isNotEmpty()
        _state.value =
            ShowsUiState(
                sort = if (hasHistory) MediaSort.FOR_YOU else MediaSort.LATEST,
                forYouAvailable = hasHistory
            )
        load(reset = true)
        viewModelScope.launch {
            // StateFlow replays its current value; drop it so init does not load twice.
            progress.revision.drop(1).collect { onProgressChanged() }
        }
    }

    fun onGenresChange(genres: Set<String>) {
        if (_state.value.genres == genres) return
        val onForYou = _state.value.sort == MediaSort.FOR_YOU
        val sort = if (onForYou && genres.isNotEmpty()) MediaSort.LATEST else _state.value.sort
        _state.update { it.copy(genres = genres, sort = sort) }
        load(reset = true)
    }

    fun onSortChange(sort: String) {
        if (_state.value.sort == sort) return
        if (sort == MediaSort.FOR_YOU && !_state.value.forYouAvailable) return
        _state.update {
            it.copy(
                sort = sort,
                // For you is the unfiltered recommendation feed, so a genre picked on another
                // tab would otherwise keep filtering an invisible filter.
                genres = if (sort == MediaSort.FOR_YOU) emptySet() else it.genres
            )
        }
        load(reset = true)
    }

    fun loadMore() {
        val current = _state.value
        if (current.loading || current.loadingMore || !current.hasMore) return
        load(reset = false)
    }

    fun retry() = load(reset = true)

    private fun onProgressChanged() {
        val available = progress.recentlyWatched(kind.name, 1).isNotEmpty()
        val current = _state.value
        if (current.sort == MediaSort.FOR_YOU) {
            if (!available) {
                activeSeedKey = null
                _state.update { it.copy(forYouAvailable = false, sort = MediaSort.LATEST) }
                load(reset = true)
                return
            }
            if (!current.forYouAvailable) {
                _state.update { it.copy(forYouAvailable = true) }
            }
            val key = suggestionKey(progress.recentlyWatched(kind.name, SUGGESTION_SEED_LIMIT))
            if (key != activeSeedKey) load(reset = true)
            return
        }
        if (current.forYouAvailable != available) {
            _state.update { it.copy(forYouAvailable = available) }
        }
    }

    private suspend fun fetchRecommendationPages(
        seeds: List<ContinueItem>,
        page: Int
    ): List<MediaPage> = coroutineScope {
        val results =
            seeds
                .map { seed ->
                    async {
                        try {
                            Result.success(api.recommendations(kind, seed.animeId, page))
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            Result.failure(error)
                        }
                    }
                }
                .awaitAll()
        val pages = results.mapNotNull { it.getOrNull() }
        if (results.isNotEmpty() && pages.isEmpty()) {
            throw results.firstNotNullOfOrNull { it.exceptionOrNull() }
                ?: IllegalStateException("Recommendations failed")
        }
        pages
    }

    private fun load(reset: Boolean) {
        val snapshot = _state.value
        val requestedPage = if (reset) 1 else currentPage + 1
        if (reset) {
            currentPage = 1
            seenSuggestionKeys = emptySet()
        }
        val forYou = snapshot.sort == MediaSort.FOR_YOU
        val seeds =
            when {
                !forYou -> emptyList()
                reset -> progress.recentlyWatched(kind.name, SUGGESTION_SEED_LIMIT)
                else -> activeSeeds
            }
        if (forYou && reset) {
            activeSeeds = seeds
            activeSeedKey = suggestionKey(seeds)
        }
        _state.update {
            it.copy(
                loading = reset,
                loadingMore = !reset,
                error = null,
                hasMore = if (reset) false else it.hasMore
            )
        }

        loadJob?.cancel()
        loadJob =
            viewModelScope.launch {
                try {
                    val result =
                        if (forYou) {
                            val pages = fetchRecommendationPages(seeds, requestedPage)
                            val watchedKeys =
                                progress
                                    .recentlyWatched(kind.name, WATCHED_HISTORY_LIMIT)
                                    .map { "${it.kind}:${it.animeId}" }
                                    .toSet()
                            val merged =
                                mergeRecommendationPages(
                                    pages = pages,
                                    excludedKeys = watchedKeys,
                                    seenKeys = seenSuggestionKeys
                                )
                            seenSuggestionKeys = merged.seenKeys
                            LoadedPage(merged.items, requestedPage, merged.hasMore)
                        } else {
                            val page =
                                api.browse(
                                    kind = kind,
                                    sort = snapshot.sort,
                                    genres = snapshot.genres,
                                    page = requestedPage
                                )
                            LoadedPage(page.items, page.page, page.hasMore)
                        }
                    currentPage = result.page
                    _state.update { state ->
                        val items =
                            if (reset) {
                                result.items.distinctBy { it.id }
                            } else {
                                (state.items + result.items).distinctBy { it.id }
                            }
                        state.copy(
                            items = items,
                            hasMore = result.hasMore,
                            loading = false,
                            loadingMore = false,
                            error = null
                        )
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    _state.update {
                        it.copy(
                            loading = false,
                            loadingMore = false,
                            error = error.message ?: error.javaClass.simpleName
                        )
                    }
                }
            }
    }

    private data class LoadedPage(val items: List<MediaCard>, val page: Int, val hasMore: Boolean)

    private companion object {
        const val WATCHED_HISTORY_LIMIT = 100
    }
}
