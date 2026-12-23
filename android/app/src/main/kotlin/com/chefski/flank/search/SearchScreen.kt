package com.chefski.flank.search

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chefski.flank.AppGraph
import com.chefski.flank.LocalGraph
import com.chefski.flank.data.facts.SearchPhase
import com.chefski.flank.data.facts.SearchQuery
import com.chefski.flank.data.model.FavoriteTeam
import com.chefski.flank.data.model.SearchCategory
import com.chefski.flank.data.store.SearchState
import com.chefski.flank.data.store.SearchStore
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.HidesKeyboardOnDrag
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.LocalScrollToTop
import com.chefski.flank.design.Motion
import com.chefski.flank.design.ScreenScaffold
import com.chefski.flank.design.SearchField
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pinnedHeader
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page

/** The last search, kept while other tabs and pages are showing. */
class SearchModel(graph: AppGraph) : ViewModel() {
    val store = SearchStore(graph.api, graph.cache, graph.recentSearches)
}

/**
 * The Search tab: teams, players and events on VLR.GG, and the matches the Matches tab has loaded.
 *
 * The keyboard stays away when the tab opens, because the suggestions are often all that's
 * needed. Tapping the tab again puts the cursor in the field.
 */
@Composable
fun SearchScreen() {
    val graph = LocalGraph.current
    val store = viewModel { SearchModel(graph) }.store
    val state by store.state.collectAsStateWithLifecycle()
    val favorites by graph.favorites.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var retries by remember { mutableIntStateOf(0) }
    var hasSuggestions by remember { mutableStateOf(false) }
    val typed = SearchQuery.normalized(query)

    LaunchedEffect(store) {
        store.reloadSaved(graph.preferences.defaultRegion.value)
        hasSuggestions = true
    }
    LaunchedEffect(store, typed, retries, hasSuggestions) {
        // The matches it looks through come from there too, and may be newer than last time.
        if (!hasSuggestions) return@LaunchedEffect
        // Something new waits for a pause in the typing. A retry, or coming back here, doesn't.
        store.search(typed, debounce = typed != store.state.value.resultsQuery)
    }
    Search(
        query, state, hasSuggestions, favorites.teams,
        onQuery = { query = it },
        onRecord = { store.recordRecentSearch(typed) },
        onRetry = { retries++ },
        onForget = store::removeRecentSearch,
        onForgetAll = store::clearRecentSearches,
    )
}

/**
 * @param hasSuggestions Whether the suggestions, however few, are in [state] by now.
 * @param onRecord The query led somewhere, so it is worth offering again.
 * @param onForget Takes one of the recent searches out.
 */
@Composable
internal fun Search(
    query: String,
    state: SearchState,
    hasSuggestions: Boolean,
    favorites: List<FavoriteTeam>,
    onQuery: (String) -> Unit,
    onRecord: () -> Unit,
    onRetry: () -> Unit,
    onForget: (String) -> Unit,
    onForgetAll: () -> Unit,
) {
    val typed = SearchQuery.normalized(query)
    val list = rememberLazyListState()
    val field = remember { FocusRequester() }
    val tabTaps = LocalScrollToTop.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(tabTaps) {
        tabTaps.collect {
            field.requestFocus()
            // The cursor can still be in the field after the back button put the keyboard away.
            keyboard?.show()
        }
    }
    HidesKeyboardOnDrag(list)

    var expanded by rememberSaveable(typed) { mutableStateOf(emptySet<SearchCategory>()) }
    val isStale = state.resultsQuery != typed
    val strength = animateFloatAsState(if (isStale) 0.4f else 1f, Motion.settle(), label = "stale")

    CompositionLocalProvider(LocalOpen provides rememberRecordingOpen(onRecord)) {
        ScreenScaffold("Search", state = list, resetKey = typed) {
            pinnedHeader {
                SearchField(
                    query, onQuery, "Teams, players, events", Modifier.gutter().padding(vertical = 6.dp),
                    focusRequester = field,
                    onSearch = onRecord,
                )
            }
            when (val phase = SearchPhase.of(query, state)) {
                SearchPhase.Suggestions -> searchSuggestions(state, hasSuggestions, favorites, onQuery, onForget, onForgetAll)
                SearchPhase.KeepTyping -> item(key = "keep typing") {
                    EmptyState(
                        Illustration.Pencil,
                        "Keep typing",
                        // Waits, so it never flashes by between two quick letters.
                        Modifier.makingWay(this, delayMillis = 400).gutter(),
                        message = "Enter at least ${SearchQuery.MINIMUM_LENGTH} characters to search.",
                    )
                }
                SearchPhase.Results -> searchResults(
                    state, isStale, { strength.value }, expanded,
                    onExpand = { expanded = if (it in expanded) expanded - it else expanded + it },
                    onRecord, onRetry,
                )
                is SearchPhase.Failed -> item(key = "failure") {
                    FailureState("Search unavailable", phase.message, phase.retryable, Modifier.makingWay(this).gutter(), onRetry)
                }
                SearchPhase.NothingFound -> item(key = "nothing") {
                    EmptyState(
                        Illustration.Magnifier, "Nothing found for “$typed”", Modifier.makingWay(this).gutter(),
                        message = "Check the spelling, or try a shorter name.",
                    )
                }
                SearchPhase.Searching -> item(key = "searching") {
                    SkeletonRows(6, showsTrailing = false, modifier = Modifier.makingWay(this).gutter().padding(top = FirstGap))
                }
            }
        }
    }
}

/** For everything below the field: what leaves is gone before what takes its place can be read. */
internal fun Modifier.makingWay(item: LazyItemScope, delayMillis: Int = 100): Modifier =
    with(item) { animateItem(fadeInSpec = Motion.settle(delayMillis), placementSpec = Motion.move(), fadeOutSpec = Motion.leave()) }

/** Opens pages as usual, and remembers the search that led to them. */
@Composable
private fun rememberRecordingOpen(onRecord: () -> Unit): (Page) -> Unit {
    val open = LocalOpen.current
    val focus = LocalFocusManager.current
    val record by rememberUpdatedState(onRecord)
    return remember(open, focus) {
        { page ->
            focus.clearFocus()
            record()
            open(page)
        }
    }
}
