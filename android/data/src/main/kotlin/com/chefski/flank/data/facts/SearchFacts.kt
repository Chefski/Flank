package com.chefski.flank.data.facts

import com.chefski.flank.data.model.SearchCategory
import com.chefski.flank.data.model.SearchEntity
import com.chefski.flank.data.model.SearchSection
import com.chefski.flank.data.model.SearchSuggestedEvent
import com.chefski.flank.data.model.V2SearchResults
import com.chefski.flank.data.model.V3EventStatus
import com.chefski.flank.data.model.V3EventSummary
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.SearchState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

object SearchQuery {
    const val MINIMUM_LENGTH = 2
    val debounce: Duration = 400.milliseconds

    fun normalized(query: String): String = query.trim()

    /** VLR.GG search ignores case, so "Sentinels" and "sentinels" share one answer. */
    fun remote(query: String): String = normalized(query).lowercase()
}

object SearchGrouping {
    /**
     * Sections in display order (Teams, Players, Events, Matches), leaving out empty ones. Hits
     * without a usable id are dropped, and duplicates keep their first position.
     */
    fun sections(results: V2SearchResults?, matches: List<V3Match>): List<SearchSection> =
        SearchCategory.entries.mapNotNull { category ->
            val items = when (category) {
                SearchCategory.Teams -> results?.teams
                SearchCategory.Players -> results?.players
                SearchCategory.Events -> results?.events
                SearchCategory.Matches -> return@mapNotNull matches.takeIf { it.isNotEmpty() }
                    ?.let { SearchSection(category, SearchSection.Rows.Matches(it)) }
            }
            items.orEmpty()
                .mapNotNull { SearchEntity.of(it, category) }
                .distinctBy { it.id }
                .takeIf { it.isNotEmpty() }
                ?.let { SearchSection(category, SearchSection.Rows.Entities(it)) }
        }

    /**
     * Matches already loaded by the Matches tab whose teams or event mention the query. The
     * search endpoint doesn't return matches, so this is the only source for that group.
     */
    fun matches(lists: List<List<V3Match>>, query: String, limit: Int = 25): List<V3Match> {
        val normalized = SearchQuery.normalized(query)
        if (normalized.isEmpty()) return emptyList()
        return lists.asSequence().flatten()
            .distinctBy { it.id }
            .filter { it.mentions(normalized) }
            .take(limit)
            .toList()
    }
}

/** Whether a team or the event is called something with [query] in it. */
fun V3Match.mentions(query: String): Boolean =
    teams.any { it.name.contains(query, ignoreCase = true) } ||
        listOfNotNull(event.name, event.series, event.stage).any { it.contains(query, ignoreCase = true) }

object SearchSuggestions {
    const val EVENT_LIMIT = 5
    const val TEAM_LIMIT = 5

    /**
     * Events happening now, from lists the app already saved: the Events tab's live list, then
     * events of live matches, then ongoing events from the upcoming list. Nothing here hits the
     * network.
     */
    fun events(
        live: List<V3EventSummary>,
        upcoming: List<V3EventSummary>,
        liveMatches: List<V3Match>,
        limit: Int = EVENT_LIMIT,
    ): List<SearchSuggestedEvent> {
        // The live list carries VLR.GG's short names ("Kickoff - Brazil"); use the upcoming
        // list's full name and dates for the same event so rows match.
        val fullById = upcoming.asReversed().associateBy { it.id }
        val fromLive = live.map { event ->
            val full = fullById[event.id] ?: event
            SearchSuggestedEvent(event.id, full.name, full.image, full.dateText ?: event.dateText, isLive = true)
        }
        val fromMatches = liveMatches.filter { it.status == V3MatchStatus.Live }.mapNotNull { match ->
            val event = match.event
            event.id?.let { SearchSuggestedEvent(it, event.name, event.image, event.stage, isLive = true) }
        }
        val fromUpcoming = upcoming.filter { it.status == V3EventStatus.Ongoing }
            .map { SearchSuggestedEvent(it.id, it.name, it.image, it.dateText, isLive = false) }
        return (fromLive + fromMatches + fromUpcoming).distinctBy { it.id }.take(limit)
    }
}

/** What the Search screen shows for what is typed. */
sealed interface SearchPhase {
    data object Suggestions : SearchPhase
    data object KeepTyping : SearchPhase
    data object Results : SearchPhase
    data class Failed(val message: String, val retryable: Boolean) : SearchPhase
    data object NothingFound : SearchPhase
    data object Searching : SearchPhase

    companion object {
        fun of(query: String, state: SearchState): SearchPhase {
            val typed = SearchQuery.normalized(query)
            val answer = state.loadState.takeIf { state.resultsQuery == typed }
            return when {
                typed.isEmpty() -> Suggestions
                typed.length < SearchQuery.MINIMUM_LENGTH -> KeepTyping
                // Earlier results stay up while the next query waits out the debounce.
                state.sections.isNotEmpty() -> Results
                answer is ListLoadState.Failed -> Failed(answer.message, answer.retryable)
                answer == ListLoadState.Empty -> NothingFound
                else -> Searching
            }
        }
    }
}
