package com.chefski.flank.events

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chefski.flank.AppGraph
import com.chefski.flank.LocalGraph
import com.chefski.flank.data.facts.emptyEventsState
import com.chefski.flank.data.facts.eventsIn
import com.chefski.flank.data.model.EventsSegment
import com.chefski.flank.data.model.V3EventListQuery
import com.chefski.flank.data.store.EventListState
import com.chefski.flank.data.store.EventListStore
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.PagingFooter
import com.chefski.flank.design.SavedDataNotice
import com.chefski.flank.design.ScreenScaffold
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.SwitchCourse
import com.chefski.flank.design.TextTabs
import com.chefski.flank.design.appearIn
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pinnedHeader
import com.chefski.flank.design.rememberSwitchCourse
import com.chefski.flank.design.slidesIn
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** The lists of the Events tab, kept while other tabs and pages are showing. */
class EventsModel(graph: AppGraph) : ViewModel() {
    /** Only marks the events that have a match on right now. */
    val live = EventListStore(V3EventListQuery.Live, graph.api, graph.cache)
    val upcoming = EventListStore(V3EventListQuery.Upcoming, graph.api, graph.cache)
    val completed = EventListStore(V3EventListQuery.Completed, graph.api, graph.cache)

    internal fun list(segment: EventsSegment) = if (segment == EventsSegment.Completed) completed else upcoming

    /** Segments keep what they loaded; only pulling down and "Try again" load them again. */
    suspend fun open(segment: EventsSegment) = coroutineScope {
        if (segment == EventsSegment.Ongoing) launch { live.fetchIfNeeded() }
        list(segment).fetchIfNeeded()
    }

    suspend fun refresh(segment: EventsSegment) = coroutineScope {
        if (segment == EventsSegment.Ongoing) launch { live.fetch() }
        list(segment).fetch()
    }
}

/** The Events tab: what is being played, what is coming up and what is over. */
@Composable
fun EventsScreen() {
    val graph = LocalGraph.current
    val model = viewModel { EventsModel(graph) }
    val live by model.live.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var segment by rememberSaveable { mutableStateOf(EventsSegment.Ongoing) }

    val store = model.list(segment)
    LaunchedEffect(model, segment) { model.open(segment) }

    EventsPage(
        segment,
        list = key(store) { store.state.collectAsStateWithLifecycle().value },
        live,
        onSegment = { segment = it },
        onRefresh = { model.refresh(segment) },
        onLoadMore = { scope.launch { model.completed.loadMore() } },
    )
}

/** @param list The list the segment is taken from: the upcoming one for Ongoing and Upcoming. */
@Composable
internal fun EventsPage(
    segment: EventsSegment,
    list: EventListState,
    live: EventListState,
    onSegment: (EventsSegment) -> Unit,
    onRefresh: suspend () -> Unit,
    onLoadMore: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val course = rememberSwitchCourse(segment, EventsSegment.entries)
    val events = remember(segment, list, live) { eventsIn(segment, list, live) }
    val liveIds = remember(segment, live) {
        if (segment == EventsSegment.Completed) emptySet() else live.events.mapTo(HashSet()) { it.id }
    }

    ScreenScaffold("Events", resetKey = segment, onRefresh = onRefresh) {
        pinnedHeader {
            TextTabs(segment, EventsSegment.entries.map { it to it.title }, Modifier.gutter().padding(bottom = 4.dp), onSelect = onSegment)
        }
        (list.loadState as? ListLoadState.ShowingSaved)?.let { saved ->
            item(key = "saved") {
                SavedDataNotice("events", saved.message, saved.isOffline, Modifier.slidesIn(course).gutter().padding(vertical = 8.dp))
            }
        }
        if (events.isEmpty()) {
            noEvents(segment, emptyEventsState(segment, list.loadState, live.loadState), course) { scope.launch { onRefresh() } }
            return@ScreenScaffold
        }
        itemsIndexed(events, key = { _, event -> "${segment.name} ${event.id}" }, contentType = { _, _ -> "event" }) { index, event ->
            EventRow(event, Modifier.animateItem().slidesIn(course).gutter().appearIn(index, segment.name), isLive = event.id in liveIds)
        }
        if (segment == EventsSegment.Completed) {
            item(key = "footer") {
                PagingFooter(
                    // Also covers a refresh, so the footer loads after it, not during.
                    isLoading = list.isLoadingMore || (list.isRefreshing && list.canLoadMore),
                    error = list.loadMoreError,
                    canLoadMore = list.canLoadMore,
                    title = "Load more events",
                    modifier = Modifier.slidesIn(course).gutter(),
                ) { onLoadMore() }
            }
        }
    }
}

private fun LazyListScope.noEvents(segment: EventsSegment, state: ListLoadState, course: SwitchCourse, onRetry: () -> Unit) {
    item(key = "${segment.name} none") {
        val modifier = Modifier.slidesIn(course).gutter()
        when (state) {
            ListLoadState.Idle, ListLoadState.Loading -> SkeletonRows(7, modifier = modifier)
            is ListLoadState.Failed -> FailureState("Events unavailable", state.message, state.retryable, modifier, onRetry)
            else -> EmptyState(
                Illustration.Trophy,
                when (segment) {
                    EventsSegment.Ongoing -> "No ongoing events"
                    EventsSegment.Upcoming -> "No upcoming events"
                    EventsSegment.Completed -> "No completed events"
                },
                modifier,
                message = "VLR.GG didn’t list any events here.",
            )
        }
    }
}
