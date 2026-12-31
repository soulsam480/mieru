package cx.miruro.app.ui.list

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cx.miruro.app.data.AiringEntry
import cx.miruro.app.data.Anime
import cx.miruro.app.data.CatalogPage
import cx.miruro.app.data.ContinueItem
import cx.miruro.app.data.MiruroApi
import cx.miruro.app.data.ProgressStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** "latest" is a distinct feed (recently aired episodes); the rest are catalogue sorts. */
const val SORT_LATEST = "latest"

/**
 * The catalogue API accepts neither "-trending" nor "latest" as a sort, so Latest (the landing
 * tab) and Trending both share the recently-aired feed.
 */
const val SORT_TRENDING = "trending"

val SORTS =
    listOf(
        SORT_LATEST to "Latest",
        SORT_TRENDING to "Trending",
        "-popularity" to "Popular",
        "-score" to "Top rated",
        "title" to "A–Z"
    )

data class ListUiState(
    val items: List<Anime> = emptyList(),
    val genres: Set<String> = emptySet(),
    val sort: String = SORT_LATEST,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val hasMore: Boolean = false,
    val continueItems: List<ContinueItem> = emptyList(),
    /** animeId -> the episode that just aired (only populated by the "Latest" feed). */
    val airings: Map<String, AiringEntry> = emptyMap()
)

class ListViewModel(private val api: MiruroApi, private val progress: ProgressStore) : ViewModel() {

    private val _state = MutableStateFlow(ListUiState(continueItems = progress.continueWatching()))
    val state: StateFlow<ListUiState> = _state.asStateFlow()

    private var cursor: String? = null

    /** The Latest feed is paged locally: one schedule call, then slices of 24. */
    private var latestPool: List<Anime> = emptyList()
    private var latestIndex = 0
    private var latestAirings: Map<String, AiringEntry> = emptyMap()
    private var endpointRevision = api.revision()
    private var loadJob: Job? = null

    init {
        load(reset = true)
    }

    /** Called when returning from the player, so "Continue watching" is fresh. */
    fun refreshProgress() {
        _state.update { it.copy(continueItems = progress.continueWatching()) }
    }

    /** Called when returning from Settings: a different server means different data. */
    fun refreshIfEndpointChanged() {
        val revision = api.revision()
        if (revision != endpointRevision) {
            endpointRevision = revision
            load(reset = true)
        }
    }

    fun onGenresChange(genres: Set<String>) {
        if (_state.value.genres == genres) return
        _state.update { it.copy(genres = genres) }
        load(reset = true)
    }

    fun onSortChange(sort: String) {
        if (_state.value.sort == sort) return
        _state.update {
            it.copy(
                sort = sort,
                // Trending/Latest are the unfiltered airing feed, so a genre picked on another
                // tab would otherwise keep filtering an invisible filter.
                genres = if (usesLatestFeedSort(sort)) emptySet() else it.genres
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

    private fun load(reset: Boolean) {
        val snapshot = _state.value
        if (reset) cursor = null

        _state.update { it.copy(loading = reset, loadingMore = !reset, error = null) }

        loadJob?.cancel()
        loadJob =
            viewModelScope.launch {
                runCatching { feedFor(snapshot, reset) }
                    .onSuccess { feed ->
                        cursor = feed.page.nextCursor
                        _state.update {
                            it.copy(
                                items = if (reset) feed.page.data else it.items + feed.page.data,
                                airings = feed.airings,
                                hasMore = feed.page.hasMore && feed.page.nextCursor != null,
                                loading = false,
                                loadingMore = false,
                                error = null
                            )
                        }
                    }
                    .onFailure { error ->
                        // The job was replaced by a newer request: its cancellation is not a
                        // failure to show the viewer.
                        if (error is CancellationException) throw error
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

    private suspend fun feedFor(snapshot: ListUiState, reset: Boolean): Feed =
        if (usesLatestFeed(snapshot)) {
            if (reset || latestPool.isEmpty()) latestFirstPage() else nextLatestPage()
        } else {
            Feed(
                api.catalog(
                    limit = PAGE_SIZE,
                    sort =
                        if (usesLatestFeedSort(snapshot.sort)) FALLBACK_SORT else snapshot.sort,
                    genres = snapshot.genres.toList(),
                    cursor = if (reset) null else cursor
                )
            )
        }

    private fun usesLatestFeedSort(sort: String): Boolean =
        sort == SORT_TRENDING || sort == SORT_LATEST

    /**
     * Trending/Latest is only the default unfiltered feed. A genre filter has to hit the whole
     * catalogue — otherwise filtering inside the week's airings returns almost nothing.
     */
    private fun usesLatestFeed(snapshot: ListUiState): Boolean =
        usesLatestFeedSort(snapshot.sort) && snapshot.genres.isEmpty()

    /**
     * What aired recently, not a catalogue sort. The schedule gives every airing of the week in
     * one call, so the feed is paged locally instead of being capped at a single screenful.
     */
    private suspend fun latestFirstPage(): Feed {
        val airings = api.recentlyAired()
        latestAirings = airings.associateBy { it.animeId }

        val newest = airings.take(MAX_LATEST_ENTRIES)
        val animeById = api.animeByIds(newest.map { it.animeId }).associateBy { it.id }
        latestPool = newest.mapNotNull { animeById[it.animeId] }
        latestIndex = 0

        return nextLatestPage()
    }

    private fun nextLatestPage(): Feed {
        val slice = latestPool.drop(latestIndex).take(LATEST_PAGE_SIZE)
        latestIndex += slice.size
        val more = latestIndex < latestPool.size

        return Feed(
            page = CatalogPage(slice, if (more) LOCAL_CURSOR else null, more),
            airings = latestAirings
        )
    }

    private data class Feed(
        val page: CatalogPage,
        val airings: Map<String, AiringEntry> = emptyMap()
    )

    private companion object {
        const val PAGE_SIZE = 15
        const val LATEST_PAGE_SIZE = 24
        const val MAX_LATEST_ENTRIES = 120
        const val LOCAL_CURSOR = "local"
        const val FALLBACK_SORT = "-popularity"
    }
}
