package com.chefski.flank.search

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.chefski.flank.OpenFold
import com.chefski.flank.Phone
import com.chefski.flank.apiAnswer
import com.chefski.flank.capture
import com.chefski.flank.data.facts.SearchGrouping
import com.chefski.flank.data.facts.SearchSuggestions
import com.chefski.flank.data.model.FavoriteTeam
import com.chefski.flank.data.model.RankingsDataModel
import com.chefski.flank.data.model.SearchCategory
import com.chefski.flank.data.model.SearchSection
import com.chefski.flank.data.model.V2SearchPayload
import com.chefski.flank.data.model.V3EventSummary
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3PageMeta
import com.chefski.flank.data.model.V3Response
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.SearchState
import com.chefski.flank.design.LocalPane
import com.chefski.flank.design.LocalScrollToTop
import com.chefski.flank.design.Pane
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page
import com.chefski.flank.rankings.V2Answer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = Phone)
class SearchTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    private val matches = apiAnswer<V3Response<List<V3Match>, JsonObject>>("results").data
    private val events = apiAnswer<V3Response<List<V3EventSummary>, V3PageMeta>>("events_upcoming").data
    private val hits = apiAnswer<V2Answer<V2SearchPayload>>("search_mixed").data.segments.results
    private val suggesting = SearchState(
        recentSearches = listOf("sentinels", "tenz", "vct 2027 china kickoff", "lev"),
        suggestedEvents = SearchSuggestions.events(live = events.take(1), upcoming = events, liveMatches = emptyList()),
        topTeams = apiAnswer<V2Answer<RankingsDataModel>>("rankings").data.segments.take(5),
        topTeamsRegion = "eu",
    )
    private val favorites = listOf(
        FavoriteTeam(2, "Sentinels", null), FavoriteTeam(2359, "LEVIATÁN", null), FavoriteTeam(624, "Paper Rex", null),
        FavoriteTeam(4915, "Natus Vincere", null), FavoriteTeam(17, "Gen.G", null), FavoriteTeam(278, "DetonatioN FocusMe", null),
    )
    private val found = SearchState(
        sections = SearchGrouping.sections(hits, matches.take(7)), loadState = ListLoadState.Loaded, resultsQuery = "sen",
    )
    private val opened = mutableListOf<Page>()
    private var records = 0

    @Composable
    private fun Shown(query: String, state: SearchState, favorites: List<FavoriteTeam> = emptyList()) {
        var typed by remember { mutableStateOf(query) }
        CompositionLocalProvider(LocalOpen provides { opened += it }) {
            Search(typed, state, hasSuggestions = true, favorites, { typed = it }, { records++ }, onRetry = {}, onForget = {}, onForgetAll = {})
        }
    }

    @Test
    fun `suggestions before anything is typed`() = screen.capture("search-suggestions") { Shown("", suggesting, favorites) }

    @Test
    fun `suggestions at the largest text size`() = screen.capture("search-suggestions-large", isDark = false, fontScale = 2f) {
        Shown("", suggesting, favorites)
    }

    @Test
    @Config(qualifiers = OpenFold)
    fun `suggestions in a narrow pane`() = screen.capture("search-suggestions-fold", isDark = false) {
        CompositionLocalProvider(LocalPane provides Pane(0.dp, 330.dp, isList = true)) {
            Box(Modifier.width(330.dp).fillMaxHeight()) { Shown("", suggesting, favorites) }
        }
    }

    @Test
    fun `nothing on the device to suggest`() = screen.capture("search-empty") { Shown("", SearchState()) }

    @Test
    fun `results by kind, and an opened one is worth remembering`() = screen.capture(
        "search-results",
        interact = {
            onNodeWithContentDescription("Sentinels").performClick()
            assertEquals(2, (opened.single() as Page.Team).teamId)
            assertEquals(1, records)
        },
    ) { Shown("sen", found) }

    @Test
    fun `a long section shows the rest when asked`() = screen.capture(
        "search-results-expanded",
        interact = {
            onNode(hasScrollToIndexAction()).performScrollToIndex(8)
            onNodeWithContentDescription("Show all 7 players").performClick()
            waitForIdle()
            onNodeWithContentDescription("Sentinal").assertIsDisplayed()
        },
    ) { Shown("sen", found) }

    @Test
    fun `matches say which day they are from`() = screen.capture(
        "search-results-matches", isDark = false, interact = { onNode(hasScrollToIndexAction()).performScrollToIndex(23) },
    ) { Shown("sen", found) }

    @Test
    fun `results at the largest text size`() = screen.capture("search-results-large", fontScale = 2f) { Shown("sen", found) }

    @Test
    fun `results of an earlier query step back`() = screen.capture("search-results-stale") { Shown("sent", found) }

    @Test
    fun `matches stay when VLR·GG can’t be searched`() = screen.capture(
        "search-results-failed", interact = { onNodeWithText("Couldn’t search VLR.GG").assertIsDisplayed() },
    ) {
        val local = SearchGrouping.sections(null, matches.take(3))
        Shown("sen", SearchState(local, ListLoadState.Failed("Check your connection and try again.", retryable = true), resultsQuery = "sen"))
    }

    @Test
    fun `one letter is too short`() = screen.capture(
        "search-short", interact = { onNodeWithText("Enter at least 2 characters to search.").assertIsDisplayed() },
    ) { Shown("s", SearchState(resultsQuery = "s")) }

    @Test
    fun `searching`() = screen.capture("search-loading") { Shown("sen", SearchState(loadState = ListLoadState.Loading, resultsQuery = "sen")) }

    @Test
    fun `nothing found`() = screen.capture("search-nothing") {
        Shown("sentinelz", SearchState(loadState = ListLoadState.Empty, resultsQuery = "sentinelz"))
    }

    @Test
    fun `the tab puts the cursor in the field and scrolling puts the keyboard away`() {
        val taps = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        screen.capture("search-focused", interact = {
            val field = onNodeWithContentDescription("Teams, players, events")
            field.assertIsNotFocused()
            taps.tryEmit(Unit)
            waitForIdle()
            field.assertIsFocused()
        }) { CompositionLocalProvider(LocalScrollToTop provides taps) { Shown("", suggesting) } }
        screen.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        screen.onNodeWithContentDescription("Teams, players, events").assertIsNotFocused()
    }

    @Test
    fun `a series has no page in the app`() {
        val rows = SearchGrouping.sections(apiAnswer<V2Answer<V2SearchPayload>>("search").data.segments.results, emptyList())
            .first { it.category == SearchCategory.Events }.rows as SearchSection.Rows.Entities
        assertNull(rows.entities.first { it.name == "Valorant Champions Tour 2027" }.page)
    }
}
