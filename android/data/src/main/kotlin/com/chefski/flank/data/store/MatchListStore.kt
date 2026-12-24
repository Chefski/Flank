package com.chefski.flank.data.store

import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchQuery
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class MatchListState(
    val matches: List<V3Match> = emptyList(),
    val loadState: ListLoadState = ListLoadState.Idle,
    /** Older pages; only results have them. */
    val paging: ListPaging,
    /**
     * When the last fetch finished, successful or not; periodic refreshes count their
     * interval from here, so a slow or timed-out request doesn't shorten the gap.
     */
    val lastFetchFinishedAt: Instant? = null,
    /**
     * When the matches shown were asked for. Doesn't move while the API is down and only
     * repeats an older answer.
     */
    val lastFreshAt: Instant? = null,
)

/**
 * One of the match lists. The first page is kept offline.
 *
 * @param onFetched Gets each first page as it arrives; the app plans its reminders from the
 *   upcoming one.
 */
class MatchListStore(
    val query: V3MatchQuery,
    private val client: VlrApiClient,
    private val cache: ListCache,
    private val clock: Clock = Clock.systemUTC(),
    private val onFetched: (List<V3Match>) -> Unit = {},
) {
    // The API rejects pages above 100.
    private val _state =
        MutableStateFlow(MatchListState(paging = ListPaging(if (query == V3MatchQuery.Results) 100 else 1)))
    val state: StateFlow<MatchListState> = _state.asStateFlow()

    private val cacheKey = ListCache.matchesKey(query.rawValue)
    private val saved = Once()

    /** Shows the offline copy until something newer arrives. */
    suspend fun loadSaved() = saved.run {
        val matches = cache.load<List<V3Match>>(cacheKey)?.distinctBy { it.id } ?: return@run
        _state.update { it.copy(matches = matches, loadState = ListLoadState.of(matches)) }
    }

    /**
     * @param keepingOlderPages Add new matches on top of the pages already loaded instead of
     *   going back to page 1.
     */
    suspend fun fetch(keepingOlderPages: Boolean = false) {
        loadSaved()
        val refresh = _state.change { state ->
            val start = state.paging.beginRefresh()
            val loadState = if (state.matches.isEmpty()) ListLoadState.Loading else state.loadState
            state.copy(loadState = loadState, paging = start.paging) to start.refresh
        }
        val askedAt = clock.instant()
        // A fetch cancelled mid-flight (e.g. by leaving the app) brought no new data, so it
        // must not push the next poll a full interval away.
        val result = attempt(onCancel = { _state.update { it.copy(paging = it.paging.endRefresh()) } }) {
            client.fetchMatchList(query)
        }
        val finishedAt = clock.instant()

        result.onFailure { error ->
            _state.update { state ->
                state.copy(
                    loadState = if (state.paging.isLatestRefresh(refresh)) {
                        ListLoadState.afterFailure(error, hasContent = state.matches.isNotEmpty())
                    } else {
                        state.loadState
                    },
                    paging = state.paging.endRefresh(),
                    lastFetchFinishedAt = finishedAt,
                )
            }
        }.onSuccess { answer ->
            val isApplied = _state.change { state ->
                val ended = state.copy(paging = state.paging.endRefresh(), lastFetchFinishedAt = finishedAt)
                val first = ended.paging.applyFirstPage(answer.value, refresh, state.matches, keepingOlderPages)
                    ?: return@change ended to false
                ended.copy(
                    matches = first.items,
                    loadState = ListLoadState.of(first.items),
                    paging = first.paging,
                    lastFreshAt = if (answer.isStale) state.lastFreshAt else askedAt,
                ) to true
            }
            if (isApplied) {
                onFetched(answer.value)
                cache.save(answer.value, cacheKey, answer.isStale)
            }
        }
    }

    /**
     * Loads the next page of older matches onto the end of the list.
     *
     * @param automatic The user scrolled near the end rather than tapping.
     */
    suspend fun loadMore(automatic: Boolean = false) {
        var next = beginPage(automatic)
        while (next != null) {
            val request = next
            attempt(onCancel = { failPage(null, request) }) { client.fetchMatchList(query, request.page).value }
                .onFailure {
                    failPage(it, request)
                    return
                }
                .onSuccess { page ->
                    val addsSomething = _state.change { state ->
                        if (!state.paging.isCurrent(request)) return@change state to true
                        val loaded = state.paging.finishPage(page, request, state.matches)
                        state.copy(matches = state.matches + loaded.newItems, paging = loaded.paging) to
                            loaded.newItems.isNotEmpty()
                    }
                    // A page of matches already listed adds nothing to scroll to: go on.
                    if (addsSomething) return
                }
            next = beginPage(automatic = true)
        }
    }

    private fun beginPage(automatic: Boolean): ListPaging.Request? = _state.change { state ->
        val start = state.paging.beginPage(automatic) ?: return@change state to null
        state.copy(paging = start.paging) to start.request
    }

    private fun failPage(error: Throwable?, request: ListPaging.Request) =
        _state.update { it.copy(paging = it.paging.failPage(error, request)) }
}
