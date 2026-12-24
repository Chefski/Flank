package com.chefski.flank.events

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.chefski.flank.data.facts.EventMatches
import com.chefski.flank.data.facts.MatchDay
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SwitchCourse
import com.chefski.flank.design.TextTabs
import com.chefski.flank.design.appearIn
import com.chefski.flank.design.gutter
import com.chefski.flank.design.slidesIn
import com.chefski.flank.match.MatchDayHeader
import com.chefski.flank.match.MatchListSkeleton
import com.chefski.flank.match.MatchRow

internal enum class EventMatchFilter(val title: String) {
    Upcoming("Upcoming"),
    Results("Results"),
}

/** An event's matches as the Matches section lists them. */
internal data class EventMatchList(
    /** Whether results are a list of their own. */
    val hasTabs: Boolean,
    val live: List<V3Match>,
    val days: List<MatchDay>,
    val hasStages: Boolean,
) {
    val isEmpty: Boolean get() = live.isEmpty() && days.isEmpty()
}

@Composable
internal fun rememberEventMatchList(matches: List<V3Match>, filter: EventMatchFilter): EventMatchList {
    val zone = LocalDateReading.current.zone
    return remember(matches, filter, zone) {
        val hasTabs = EventMatches.hasTabs(matches)
        val results = EventMatches.results(matches)
        val showsResults = if (hasTabs) filter == EventMatchFilter.Results else results.isNotEmpty()
        EventMatchList(
            hasTabs,
            live = if (showsResults) emptyList() else EventMatches.of(matches, zone).live,
            days = MatchDay.grouping(if (showsResults) results else EventMatches.upcoming(matches), zone),
            hasStages = EventMatches.hasStages(matches),
        )
    }
}

/**
 * All of an event's matches by day. Results only get a tab of their own while there is something
 * still to be played.
 */
internal fun LazyListScope.matchesContent(
    list: EventMatchList,
    state: ListLoadState,
    filter: EventMatchFilter,
    onFilter: (EventMatchFilter) -> Unit,
    course: SwitchCourse,
    filterCourse: SwitchCourse,
    onRetry: () -> Unit,
) {
    if (list.isEmpty) {
        section("matches none", course) {
            piece("none") { modifier ->
                when (state) {
                    ListLoadState.Idle, ListLoadState.Loading -> MatchListSkeleton(modifier.gutter())
                    is ListLoadState.Failed ->
                        FailureState("Matches unavailable", state.message, state.retryable, modifier.gutter(), onRetry)
                    else -> EmptyState(
                        Illustration.Calendar,
                        "No matches yet",
                        modifier.gutter(),
                        message = "VLR.GG hasn’t scheduled any matches for this event.",
                    )
                }
            }
        }
        return
    }
    if (list.hasTabs) {
        item(key = "matches tabs") {
            TextTabs(
                filter,
                EventMatchFilter.entries.map { it to it.title },
                Modifier.slidesIn(course).gutter().padding(top = 8.dp),
                onSelect = onFilter,
            )
        }
    }
    val name = if (list.hasTabs) "matches ${filter.name}" else "matches"
    section(name, course, top = if (list.hasTabs) 8.dp else SectionTop) {
        var order = 0
        fun heading(key: String, content: @Composable (Modifier) -> Unit) {
            val gap = if (all.isEmpty()) 0.dp else 24.dp
            val place = order
            piece(key, "day") { modifier ->
                content(modifier.slidesIn(filterCourse).gutter().padding(top = gap, bottom = 4.dp).appearIn(place, name))
            }
        }
        fun rows(matches: List<V3Match>) {
            for (match in matches) {
                val place = order++
                piece("${match.id}", "match") { modifier ->
                    MatchRow(
                        match,
                        modifier.slidesIn(filterCourse).gutter().appearIn(place, name),
                        note = EventMatches.note(match, list.hasStages),
                    )
                }
            }
        }
        if (list.live.isNotEmpty()) {
            heading("live") { SectionTitle("Live now", it) }
            rows(list.live)
        }
        for (day in list.days) {
            heading("day ${day.date}") { MatchDayHeader(day.date, it) }
            rows(day.matches)
        }
    }
}
