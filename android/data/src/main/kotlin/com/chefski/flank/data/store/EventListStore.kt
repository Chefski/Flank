package com.chefski.flank.data.store

import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.api.userMessage
import com.chefski.flank.data.model.V3EventListQuery
import com.chefski.flank.data.model.V3EventSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class EventListState(
    val events: List<V3EventSummary> = emptyList(),
    val loadState: ListLoadState = ListLoadState.Idle,
    val isLoadingMore: Boolean = false,
    val canLoadMore: Boolean = false,
    val loadMoreError: String? = null,
    /**
     * True while a first-page fetch is in flight. "Load more" waits for it: until it lands,
     * the next page still belongs to the old list.
     */
    val isRefreshing: Boolean = false,
    /** Whether a first-page fetch succeeded since launch; the offline copy doesn't count. */
    val hasLoaded: Boolean = false,
    internal val nextPage: Int = 2,
    /**
     * Bumped by each first-page fetch so an older "load more" can't append to a list that was
     * refreshed underneath it.
     */
    internal val generation: Int = 0,
)

/**
 * One list of the Events tab. The first page is kept offline; completed events page further
 * on demand.
 */
class EventListStore(
    val query: V3EventListQuery,
    private val client: VlrApiClient,
    private val cache: ListCache,
) {
    private val _state = MutableStateFlow(EventListState())
    val state: StateFlow<EventListState> = _state.asStateFlow()

    private val cacheKey = ListCache.eventsKey(query.rawValue)
    private val saved = Once()

    /** Shows the offline copy until something newer arrives. */
    suspend fun loadSaved() = saved.run {
        val events = cache.load<List<V3EventSummary>>(cacheKey) ?: return@run
        _state.update {
            it.copy(
                events = events,
                loadState = ListLoadState.of(events),
                canLoadMore = query.supportsPagination && events.isNotEmpty(),
            )
        }
    }

    /**
     * Fetches unless this list already loaded this session, so switching segments keeps the
     * pages already shown. Pull-to-refresh and retry call [fetch] instead.
     */
    suspend fun fetchIfNeeded() {
        if (!state.value.hasLoaded) fetch()
    }

    suspend fun fetch() {
        loadSaved()
        val request = _state.change { state ->
            val generation = state.generation + 1
            state.copy(
                generation = generation,
                isRefreshing = true,
                // A "load more" still in flight belongs to the old list and will be dropped.
                isLoadingMore = false,
                loadState = if (state.events.isEmpty()) ListLoadState.Loading else state.loadState,
            ) to generation
        }
        attempt(onCancel = { updateIfCurrent(request) { it.copy(isRefreshing = false) } }) {
            client.fetchEvents(query).distinctBy { it.id }
        }.onSuccess { events ->
            val isApplied = updateIfCurrent(request) {
                it.copy(
                    events = events,
                    loadState = ListLoadState.of(events),
                    nextPage = 2,
                    canLoadMore = query.supportsPagination && events.isNotEmpty(),
                    loadMoreError = null,
                    hasLoaded = true,
                    isRefreshing = false,
                )
            }
            if (isApplied) cache.save(events, cacheKey)
        }.onFailure { error ->
            updateIfCurrent(request) {
                it.copy(
                    loadState = ListLoadState.afterFailure(error, hasContent = it.events.isNotEmpty()),
                    isRefreshing = false,
                )
            }
        }
    }

    suspend fun loadMore() {
        val (request, page) = _state.change { state ->
            if (!state.canLoadMore || state.isLoadingMore || state.isRefreshing || state.nextPage > MAXIMUM_PAGE) {
                return
            }
            state.copy(isLoadingMore = true, loadMoreError = null) to (state.generation to state.nextPage)
        }
        attempt(onCancel = { updateIfCurrent(request) { it.copy(isLoadingMore = false) } }) {
            client.fetchEvents(query, page)
        }.onSuccess { response ->
            updateIfCurrent(request) { state ->
                val known = state.events.mapTo(HashSet()) { it.id }
                val newEvents = response.distinctBy { it.id }.filter { it.id !in known }
                state.copy(
                    events = state.events + newEvents,
                    isLoadingMore = false,
                    // The API doesn't report a page count, so an empty or repeated page is the end.
                    canLoadMore = newEvents.isNotEmpty() && page + 1 <= MAXIMUM_PAGE,
                    nextPage = if (newEvents.isEmpty()) page else page + 1,
                )
            }
        }.onFailure { error ->
            updateIfCurrent(request) { it.copy(isLoadingMore = false, loadMoreError = error.userMessage) }
        }
    }

    /** Leaves a list alone that has been refreshed since [request]. */
    private inline fun updateIfCurrent(request: Int, transform: (EventListState) -> EventListState): Boolean =
        _state.change { if (it.generation == request) transform(it) to true else it to false }

    private companion object {
        /** The API rejects pages above 100. */
        const val MAXIMUM_PAGE = 100
    }
}
