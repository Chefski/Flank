package com.chefski.flank.matches

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chefski.flank.AppGraph
import com.chefski.flank.LocalGraph
import com.chefski.flank.R
import com.chefski.flank.data.facts.MatchDay
import com.chefski.flank.data.model.FavoriteTeamMatcher
import com.chefski.flank.data.model.HomeMatchList
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchQuery
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.LiveScorePolling
import com.chefski.flank.data.store.MatchListState
import com.chefski.flank.design.CircleIconButton
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.LocalNow
import com.chefski.flank.design.LocalReduceMotion
import com.chefski.flank.design.Motion
import com.chefski.flank.design.Notice
import com.chefski.flank.design.PagingFooter
import com.chefski.flank.design.SavedDataNotice
import com.chefski.flank.design.ScreenScaffold
import com.chefski.flank.design.SearchField
import com.chefski.flank.design.SmallPillButton
import com.chefski.flank.design.Space
import com.chefski.flank.design.SwitchCourse
import com.chefski.flank.design.TextTabs
import com.chefski.flank.design.Type
import com.chefski.flank.design.appearIn
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pinnedHeader
import com.chefski.flank.design.rememberSwitchCourse
import com.chefski.flank.design.slidesIn
import com.chefski.flank.design.tabular
import com.chefski.flank.match.MatchCardDeck
import com.chefski.flank.match.MatchCardLink
import com.chefski.flank.match.MatchCardSkeleton
import com.chefski.flank.match.MatchDayHeader
import com.chefski.flank.match.MatchListSkeleton
import com.chefski.flank.match.MatchRow
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The lists of the Matches tab, kept while other tabs and pages are showing. */
class MatchesModel(graph: AppGraph) : ViewModel() {
    val upcoming = graph.matchList(V3MatchQuery.Upcoming)
    val results = graph.matchList(V3MatchQuery.Results)
    val live = graph.matchList(V3MatchQuery.LiveScore)

    suspend fun refresh() = coroutineScope {
        listOf(live, upcoming, results).map { async { it.fetch() } }.awaitAll()
    }
}

/** What the card above the list shows. */
private sealed interface Lead {
    data class Live(val matches: List<V3Match>) : Lead
    data class Next(val match: V3Match) : Lead
    data object Loading : Lead
    data object Nothing : Lead

    /** What the space is used for, so a new score doesn't count as a new card. */
    val stage: Any
        get() = when (this) {
            is Live -> if (matches.size > 1) "deck" else "live"
            is Next -> match.id
            Loading -> "loading"
            Nothing -> "nothing"
        }
}

/** The Matches tab: what is on now (or next), then everything coming up or just played. */
@Composable
fun MatchesScreen() {
    val graph = LocalGraph.current
    val model = viewModel { MatchesModel(graph) }
    val upcoming by model.upcoming.state.collectAsStateWithLifecycle()
    val results by model.results.state.collectAsStateWithLifecycle()
    val live by model.live.state.collectAsStateWithLifecycle()
    val favorites by graph.favorites.state.collectAsStateWithLifecycle()
    val favoritesOnly by graph.preferences.favoritesOnly.collectAsStateWithLifecycle()
    val open = LocalOpen.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var list by rememberSaveable { mutableStateOf(graph.preferences.defaultTab.value) }
    var isSearching by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    val course = rememberSwitchCourse(list, HomeMatchList.entries)

    KeepsFresh(model, list)

    // The favourites filter only applies while there are favourites to filter by.
    val isFilteringFavorites = favoritesOnly && favorites.ids.isNotEmpty()
    val matcher = remember(favorites) { FavoriteTeamMatcher(favorites.teams) }
    val filter = MatchFilter(if (isFilteringFavorites) matcher else null, search.trim())
    val now = LocalNow.current.value

    val next = remember(upcoming.matches, matcher, isFilteringFavorites, now) {
        nextMatch(upcoming.matches, matcher, isFilteringFavorites, now)
    }
    val lead = when {
        live.matches.isNotEmpty() -> Lead.Live(live.matches)
        next != null -> Lead.Next(next)
        // Only a first load that can still end in a card holds a place for one.
        live.loadState.isFirstLoad || (upcoming.matches.isEmpty() && upcoming.loadState.isFirstLoad) -> Lead.Loading
        else -> Lead.Nothing
    }
    val below = if (list == HomeMatchList.Upcoming) upcoming.loadState else results.loadState
    // Left out while the list below failed too: it says the same, and its retry covers both.
    val isLiveUnavailable = live.matches.isEmpty() && live.loadState.isFailed && !below.isFailed

    ScreenScaffold(
        "Matches",
        state = listState,
        resetKey = list,
        onRefresh = model::refresh,
        trailing = {
            if (favorites.ids.isNotEmpty()) {
                CircleIconButton(
                    if (favoritesOnly) R.drawable.ic_star_on else R.drawable.ic_star,
                    "Show only favourite teams",
                    isOn = favoritesOnly,
                    tint = Flank.colors.brand,
                ) { graph.preferences.setFavoritesOnly(!favoritesOnly) }
            }
            CircleIconButton(R.drawable.ic_settings, "Settings") { open(Page.Settings) }
        },
    ) {
        item(key = "lead") {
            AnimatedVisibility(
                !isSearching && (lead != Lead.Nothing || isLiveUnavailable),
                enter = Motion.makingWayIn(LocalReduceMotion.current),
                exit = Motion.makingWayOut(LocalReduceMotion.current),
            ) {
                LeadCard(lead, live.loadState, isLiveUnavailable) { scope.launch { model.live.fetch() } }
            }
        }
        pinnedHeader {
            ListHeader(
                list,
                { list = it },
                isSearching,
                onSearching = {
                    isSearching = it
                    // Searching starts at the top of the list, wherever the button was pressed.
                    if (it) scope.launch { listState.scrollToItem(0) } else search = ""
                },
                search,
                { search = it },
            )
        }
        when (list) {
            HomeMatchList.Upcoming -> upcomingList(
                upcoming, filter, course, leadMatch = (lead as? Lead.Next)?.match.takeIf { !isSearching },
            ) { retry(scope, model, list) }
            HomeMatchList.Results -> resultsList(results, filter, course, onRetry = { retry(scope, model, list) }) { automatic ->
                scope.launch { model.results.loadMore(automatic) }
            }
        }
    }

    LoadsMoreNearEnd(
        isActive = list == HomeMatchList.Results && !filter.isOn,
        isNearEnd = remember(listState) {
            derivedStateOf {
                val layout = listState.layoutInfo
                (layout.visibleItemsInfo.lastOrNull()?.index ?: 0) >= layout.totalItemsCount - 10
            }
        }.value,
        count = results.matches.size,
    ) { model.results.loadMore(automatic = true) }
}

/** The match to look forward to: a favourite team's next one, or else the first of all. */
private fun nextMatch(upcoming: List<V3Match>, matcher: FavoriteTeamMatcher, favoritesOnly: Boolean, now: Instant): V3Match? {
    // A match that should have begun stays a while, until the live list picks it up.
    val earliest = now.minus(Duration.ofMinutes(15))
    val ahead = upcoming.filter { it.status == V3MatchStatus.Scheduled && it.startsAt?.isAfter(earliest) == true }
    val favorite = ahead.firstOrNull(matcher::matches)
    return if (favoritesOnly) favorite else favorite ?: ahead.firstOrNull()
}

private fun retry(scope: CoroutineScope, model: MatchesModel, list: HomeMatchList) {
    scope.launch { (if (list == HomeMatchList.Upcoming) model.upcoming else model.results).fetch() }
    if (model.live.state.value.loadState.isFailed) scope.launch { model.live.fetch() }
}

/** What is left of a list by the favourites button and the search field. */
private data class MatchFilter(val favorites: FavoriteTeamMatcher?, val search: String) {
    val isOn get() = favorites != null || search.isNotEmpty()

    fun apply(matches: List<V3Match>): List<V3Match> {
        if (!isOn) return matches
        return matches.filter { match ->
            (favorites == null || favorites.matches(match)) && (search.isEmpty() || match.mentions(search))
        }
    }

    private fun V3Match.mentions(text: String) = teams.any { it.name.contains(text, ignoreCase = true) } ||
        listOf(event.name, event.stage, event.series).any { it?.contains(text, ignoreCase = true) == true }
}

// MARK: Refreshing

/**
 * Loads the list that is showing, and refreshes live scores while Matches is on screen. Coming
 * back to it after the interval refreshes straight away.
 */
@Composable
private fun KeepsFresh(model: MatchesModel, list: HomeMatchList) {
    val graph = LocalGraph.current
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(list, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (list == HomeMatchList.Results) {
                // The card above the results shows the next match.
                if (model.upcoming.state.value.lastFetchFinishedAt == null) launch { model.upcoming.fetch() }
                // Runs again on the way back from a match, so keep the pages loaded.
                model.results.fetch(keepingOlderPages = true)
            } else {
                model.upcoming.fetch()
            }
        }
    }
    LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val state = model.live.state.value
                val interval = LiveScorePolling.interval(state.matches.isNotEmpty(), state.loadState).inWholeMilliseconds
                val elapsed = state.lastFetchFinishedAt?.let { Duration.between(it, Instant.now()).toMillis() } ?: interval
                if (elapsed < interval) delay(interval - elapsed) else model.live.fetch()
            }
        }
    }
    val live by model.live.state.collectAsStateWithLifecycle()
    LaunchedEffect(live.lastFreshAt) { if (live.lastFreshAt != null) graph.follows.refresh() }
}

@Composable
private fun LoadsMoreNearEnd(isActive: Boolean, isNearEnd: Boolean, count: Int, onLoad: suspend () -> Unit) {
    LaunchedEffect(isActive, isNearEnd, count) { if (isActive && isNearEnd && count > 0) onLoad() }
}

// MARK: Lead

/** The one bold thing on the tab: the live matches, or the next one when nothing is on. */
@Composable
private fun LeadCard(lead: Lead, liveState: ListLoadState, isUnavailable: Boolean, onRetry: () -> Unit) {
    Column(Modifier.gutter().padding(top = 6.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        AnimatedContent(
            lead,
            transitionSpec = {
                fadeIn(Motion.settle(80)) togetherWith fadeOut(Motion.leave()) using SizeTransform(clip = false) { _, _ -> Motion.move() }
            },
            contentKey = { it.stage },
            label = "lead",
        ) { shown ->
            when (shown) {
                is Lead.Live -> MatchCardDeck(shown.matches)
                is Lead.Next -> MatchCardLink(shown.match, Modifier.fillMaxWidth())
                Lead.Loading -> MatchCardSkeleton()
                Lead.Nothing -> {}
            }
        }
        if (lead is Lead.Live && liveState is ListLoadState.ShowingSaved) {
            SavedDataNotice("matches", liveState.message, liveState.isOffline)
        }
        if (isUnavailable) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Notice("Live scores unavailable", Modifier.weight(1f), icon = R.drawable.ic_no_signal)
                SmallPillButton("Try again", onClick = onRetry)
            }
        }
    }
}

/**
 * Upcoming or Results, and a magnifier that opens into a field for narrowing them down. The tabs
 * stay: one search looks through both lists.
 */
@Composable
private fun ListHeader(
    list: HomeMatchList,
    onList: (HomeMatchList) -> Unit,
    isSearching: Boolean,
    onSearching: (Boolean) -> Unit,
    search: String,
    onSearch: (String) -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    var isFocused by remember { mutableStateOf(false) }
    Column(Modifier.gutter().padding(bottom = 4.dp)) {
        AnimatedVisibility(isSearching, enter = Motion.makingWayIn(reduceMotion, 40), exit = Motion.makingWayOut(reduceMotion)) {
            SearchField(
                search,
                onSearch,
                "Team or event",
                Modifier.padding(bottom = 4.dp),
                // Not on the way back from a match opened from the search.
                opensFocused = search.isEmpty(),
                onFocusChange = { focused ->
                    // Leaving an empty field ends the search: it has no Cancel button then.
                    if (isFocused && !focused && search.isEmpty()) onSearching(false)
                    isFocused = focused
                },
                onCancel = { onSearching(false) },
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextTabs(list, HomeMatchList.entries.map { it to it.title }, Modifier.weight(1f), onSelect = onList)
            AnimatedVisibility(
                !isSearching,
                enter = fadeIn(Motion.settle(120)) + scaleIn(Motion.move(), 0.5f),
                exit = fadeOut(Motion.leave()) + scaleOut(Motion.press(), 0.5f),
            ) { CircleIconButton(R.drawable.ic_search, "Search matches") { onSearching(true) } }
        }
    }
}

// MARK: Lists

private fun LazyListScope.upcomingList(
    state: MatchListState,
    filter: MatchFilter,
    course: SwitchCourse,
    leadMatch: V3Match?,
    onRetry: () -> Unit,
) {
    val matches = filter.apply(state.matches)
    // The card above already shows it, so the list goes on from there. Further down it stays:
    // that is where someone reading day by day looks for it.
    val isFirstInLead = leadMatch != null && matches.firstOrNull()?.id == leadMatch.id
    val rows = if (isFirstInLead) matches.drop(1) else matches
    if (isFirstInLead && rows.isEmpty()) {
        savedNotice(state.loadState, course)
        item(key = "nothing else") {
            Text(
                if (filter.favorites != null) "Nothing else coming up for your teams" else "Nothing else coming up",
                Modifier.slidesIn(course).gutter().padding(vertical = Space.row),
                style = Type.callout,
                color = Flank.colors.inkSoft,
            )
        }
        return
    }
    matchList(
        "upcoming", rows, state.loadState, filter, course,
        emptyTitle = when {
            filter.favorites != null -> "No upcoming matches for your teams"
            filter.search.isEmpty() -> "No upcoming matches"
            else -> "No upcoming matches found"
        },
        emptyIllustration = Illustration.Calendar,
        onRetry,
    )
}

private fun LazyListScope.resultsList(
    state: MatchListState,
    filter: MatchFilter,
    course: SwitchCourse,
    onRetry: () -> Unit,
    onLoadMore: (Boolean) -> Unit,
) {
    matchList(
        "results", filter.apply(state.matches), state.loadState, filter, course,
        emptyTitle = when {
            filter.favorites != null -> "No recent results for your teams"
            filter.search.isEmpty() -> "No results yet"
            else -> "No results found"
        },
        emptyIllustration = Illustration.Trophy,
        onRetry,
    )
    if (state.matches.isEmpty()) return
    item(key = "footer") {
        Column(Modifier.slidesIn(course).gutter()) {
            if (filter.isOn && state.paging.canLoadMore) {
                // A page can hold no match for the filter; say the tap did something.
                Text(
                    "Looked through the latest ${state.matches.size} results",
                    Modifier.fillMaxWidth().padding(top = 20.dp),
                    style = Type.footnote.tabular,
                    color = Flank.colors.inkSoft,
                    textAlign = TextAlign.Center,
                )
            }
            PagingFooter(
                // Also covers a refresh, so the button appears (and loads) after it.
                isLoading = state.paging.isLoadingMore || (state.paging.isRefreshing && state.paging.canLoadMore),
                error = state.paging.error,
                canLoadMore = state.paging.canLoadMore,
                title = "Load older results",
                loadsAutomatically = !filter.isOn,
                onLoad = onLoadMore,
            )
        }
    }
}

private fun LazyListScope.savedNotice(state: ListLoadState, course: SwitchCourse) {
    if (state is ListLoadState.ShowingSaved) {
        item(key = "saved") {
            SavedDataNotice("matches", state.message, state.isOffline, Modifier.slidesIn(course).gutter().padding(vertical = 8.dp))
        }
    }
}

/** @param name Tells the two lists apart, so that each has its own rows and entrance. */
private fun LazyListScope.matchList(
    name: String,
    matches: List<V3Match>,
    state: ListLoadState,
    filter: MatchFilter,
    course: SwitchCourse,
    emptyTitle: String,
    emptyIllustration: Illustration,
    onRetry: () -> Unit,
) {
    savedNotice(state, course)
    if (matches.isEmpty()) {
        item(key = "$name none") {
            val modifier = Modifier.slidesIn(course).gutter()
            when (state) {
                ListLoadState.Idle, ListLoadState.Loading -> MatchListSkeleton(modifier)
                is ListLoadState.Failed -> FailureState("Matches unavailable", state.message, state.retryable, modifier, onRetry)
                else -> EmptyState(
                    when {
                        filter.search.isNotEmpty() -> Illustration.Magnifier
                        filter.favorites != null -> Illustration.Star
                        else -> emptyIllustration
                    },
                    emptyTitle,
                    modifier,
                )
            }
        }
        return
    }
    var order = 0
    MatchDay.grouping(matches).forEachIndexed { index, day ->
        val first = order
        item(key = "$name ${day.date}", contentType = "day") {
            MatchDayHeader(
                day.date,
                Modifier.animateItem().slidesIn(course).gutter().padding(top = if (index == 0) 8.dp else 24.dp, bottom = 4.dp).appearIn(first, name),
            )
        }
        for (match in day.matches) {
            val place = order++
            item(key = "$name ${match.id}", contentType = "match") {
                MatchRow(match, Modifier.animateItem().slidesIn(course).gutter().appearIn(place, name))
            }
        }
    }
}
