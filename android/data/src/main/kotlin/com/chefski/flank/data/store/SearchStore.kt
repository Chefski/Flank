package com.chefski.flank.data.store

import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.facts.SearchGrouping
import com.chefski.flank.data.facts.SearchQuery
import com.chefski.flank.data.facts.SearchSuggestions
import com.chefski.flank.data.model.Rankings
import com.chefski.flank.data.model.RankingsRegion
import com.chefski.flank.data.model.SearchSection
import com.chefski.flank.data.model.SearchSuggestedEvent
import com.chefski.flank.data.model.V2SearchResults
import com.chefski.flank.data.model.V3EventListQuery
import com.chefski.flank.data.model.V3EventSummary
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchQuery
import com.chefski.flank.data.prefs.RecentSearchesStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SearchState(
    val sections: List<SearchSection> = emptyList(),
    val loadState: ListLoadState = ListLoadState.Idle,
    val recentSearches: List<String> = emptyList(),
    /** The query the current [sections] and [loadState] belong to. */
    val resultsQuery: String = "",
    /** Shown on the empty Search screen; read from saved lists, never fetched. */
    val suggestedEvents: List<SearchSuggestedEvent> = emptyList(),
    val topTeams: List<Rankings> = emptyList(),
    /** Rankings region code of [topTeams]. */
    val topTeamsRegion: String = RankingsRegion.DEFAULT_ID,
)

/**
 * Global search across VLR.GG teams, players and events, plus matches already loaded by the
 * Matches tab.
 */
class SearchStore(
    private val client: VlrApiClient,
    private val cache: ListCache,
    private val recents: RecentSearchesStore,
) {
    private val _state = MutableStateFlow(SearchState(recentSearches = recents.load()))
    val state: StateFlow<SearchState> = _state.asStateFlow()

    /** Newest data first: live, upcoming, results. */
    @Volatile
    private var localMatchLists: List<List<V3Match>>? = null

    /**
     * Answers already fetched this session, so editing back to an earlier query doesn't hit
     * VLR.GG again.
     */
    private val remoteCache = object : LinkedHashMap<String, V2SearchResults>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, V2SearchResults>) = size > REMOTE_CACHE_LIMIT
    }

    /** Re-reads the match lists the Matches tab saved. */
    suspend fun reloadLocalMatches() {
        localMatchLists = listOf(V3MatchQuery.LiveScore, V3MatchQuery.Upcoming, V3MatchQuery.Results)
            .map { cache.load<List<V3Match>>(ListCache.matchesKey(it.rawValue)).orEmpty() }
    }

    /**
     * Re-reads the saved lists the empty-screen suggestions come from.
     *
     * @param defaultRegion The region whose best teams are suggested.
     */
    suspend fun reloadSuggestions(defaultRegion: String) {
        ensureLocalMatches()
        val events = SearchSuggestions.events(
            live = savedEvents(V3EventListQuery.Live),
            upcoming = savedEvents(V3EventListQuery.Upcoming),
            liveMatches = localMatchLists?.firstOrNull().orEmpty(),
        )
        val rankings = cache.load<List<Rankings>>(ListCache.rankingsKey(defaultRegion)).orEmpty()
        _state.update {
            it.copy(
                suggestedEvents = events,
                topTeams = rankings.take(SearchSuggestions.TEAM_LIMIT),
                topTeamsRegion = defaultRegion,
            )
        }
    }

    /** Both of the above, for when the screen appears. */
    suspend fun reloadSaved(defaultRegion: String) {
        reloadLocalMatches()
        reloadSuggestions(defaultRegion)
    }

    /**
     * Waits for a pause in the typing, then searches. Cancel it when the query changes.
     *
     * @param debounce False to go ahead at once, as for a retry.
     */
    suspend fun search(rawQuery: String, debounce: Boolean = true) {
        val query = SearchQuery.normalized(rawQuery)
        if (query.length < SearchQuery.MINIMUM_LENGTH) {
            _state.update {
                it.copy(sections = emptyList(), loadState = ListLoadState.Idle, resultsQuery = query)
            }
            return
        }
        ensureLocalMatches()
        val matches = SearchGrouping.matches(localMatchLists.orEmpty(), query)

        val key = SearchQuery.remote(query)
        synchronized(remoteCache) { remoteCache[key] }?.let {
            show(it, matches, query)
            return
        }
        if (debounce) delay(SearchQuery.debounce)

        _state.update {
            it.copy(
                resultsQuery = query,
                sections = SearchGrouping.sections(null, matches),
                loadState = ListLoadState.Loading,
            )
        }
        attempt { client.search(query) }
            .onSuccess { results ->
                synchronized(remoteCache) { remoteCache[key] = results }
                show(results, matches, query)
            }
            .onFailure { error ->
                _state.update { it.copy(loadState = ListLoadState.afterFailure(error, hasContent = false)) }
            }
    }

    fun recordRecentSearch(query: String) = _state.update { it.copy(recentSearches = recents.record(query)) }

    fun removeRecentSearch(query: String) = _state.update { it.copy(recentSearches = recents.remove(query)) }

    fun clearRecentSearches() {
        recents.clear()
        _state.update { it.copy(recentSearches = emptyList()) }
    }

    private fun show(results: V2SearchResults, matches: List<V3Match>, query: String) {
        val sections = SearchGrouping.sections(results, matches)
        _state.update {
            it.copy(resultsQuery = query, sections = sections, loadState = ListLoadState.of(sections))
        }
    }

    private suspend fun ensureLocalMatches() {
        if (localMatchLists == null) reloadLocalMatches()
    }

    private suspend fun savedEvents(query: V3EventListQuery): List<V3EventSummary> =
        cache.load<List<V3EventSummary>>(ListCache.eventsKey(query.rawValue)).orEmpty()

    private companion object {
        const val REMOTE_CACHE_LIMIT = 30
    }
}
