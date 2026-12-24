package com.chefski.flank.rankings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import com.chefski.flank.OpenFold
import com.chefski.flank.Phone
import com.chefski.flank.apiAnswer
import com.chefski.flank.capture
import com.chefski.flank.data.model.RankingsBoard
import com.chefski.flank.data.model.RankingsDataModel
import com.chefski.flank.data.model.StatsDataModel
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.RankingsState
import com.chefski.flank.data.store.StatsState
import com.chefski.flank.design.FlankTab
import com.chefski.flank.design.LocalLogos
import com.chefski.flank.design.LocalPane
import com.chefski.flank.design.LocalWindowLayout
import com.chefski.flank.design.LogoLibrary
import com.chefski.flank.design.Pane
import com.chefski.flank.nav.FlankShell
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.LocalPageBeside
import com.chefski.flank.nav.Navigator
import com.chefski.flank.nav.Page
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** How the older endpoints wrap what they send. */
@Serializable
internal data class V2Answer<Value>(val data: Value)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = Phone)
class RankingsTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    private val ranked = apiAnswer<V2Answer<RankingsDataModel>>("rankings").data.segments
    private val teams = RankingsState(ranked, ListLoadState.Loaded, "eu")
    private val players = StatsState(apiAnswer<V2Answer<StatsDataModel>>("stats").data.segments, ListLoadState.Loaded)
    private val opened = mutableListOf<Page>()

    @Composable
    private fun Shown(
        teams: RankingsState = this.teams,
        players: StatsState = this.players,
        board: RankingsBoard = RankingsBoard.Teams,
    ) {
        var choice by remember { mutableStateOf(RankingsChoice("eu", board)) }
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val logos = remember { LogoLibrary(context, SingletonImageLoader.get(context), scope) }
        CompositionLocalProvider(LocalOpen provides { opened += it }, LocalLogos provides logos) {
            Rankings(choice, teams, players, { choice = it }, onRefresh = {}, onRetry = {})
        }
    }

    @Test
    fun `the best three stand on a podium above the others`() = screen.capture(
        "rankings-teams",
        interact = {
            onNodeWithContentDescription("Rank 1, Team Vitality, record 35–20").performClick()
            assertEquals(2059, (opened.single() as Page.Team).teamId)
        },
    ) { Shown() }

    @Test
    fun `teams in the light`() = screen.capture("rankings-teams-light", isDark = false) { Shown() }

    @Test
    fun `at the largest text size everyone gets a row`() = screen.capture("rankings-teams-large", fontScale = 2f) { Shown() }

    @Test
    @Config(qualifiers = OpenFold)
    fun `teams beside the page of one of them`() = screen.capture("rankings-teams-fold") {
        val beside = ranked[4].page(isDark = true)
        CompositionLocalProvider(LocalPane provides Pane(0.dp, 330.dp, isList = true), LocalPageBeside provides beside) {
            Box(Modifier.width(330.dp).fillMaxHeight()) { Shown() }
        }
    }

    @Test
    fun `teams that haven’t loaded`() = screen.capture("rankings-teams-loading") {
        Shown(RankingsState(loadState = ListLoadState.Loading, region = "eu"))
    }

    @Test
    fun `saved rankings say that they are saved`() = screen.capture("rankings-teams-saved") {
        Shown(teams.copy(loadState = ListLoadState.ShowingSaved("No connection", isOffline = true)))
    }

    @Test
    fun `rankings that can’t be loaded offer another try`() = screen.capture(
        "rankings-teams-failed", interact = { onNodeWithText("Try again").assertIsDisplayed() },
    ) {
        Shown(RankingsState(loadState = ListLoadState.Failed("The VLR API returned HTTP status 500.", retryable = true), region = "eu"))
    }

    @Test
    fun `picking a region`() = screen.capture(
        "rankings-region", interact = { onNodeWithContentDescription("Region, Europe").performClick() },
    ) { Shown() }

    @Test
    fun `a search ignores case and accents`() = screen.capture(
        "rankings-search",
        interact = {
            onNodeWithContentDescription("Search teams").performClick()
            waitForIdle()
            onNodeWithContentDescription("Search teams").performTextInput("vitálity")
            waitForIdle()
            onNodeWithContentDescription("Rank 1, Team Vitality, record 35–20").assertIsDisplayed()
        },
    ) { Shown() }

    @Test
    fun `a search that is cleared gives the region back`() = screen.capture(
        "rankings-search-cleared",
        interact = {
            onNodeWithContentDescription("Search teams").performClick()
            waitForIdle()
            onNodeWithContentDescription("Search teams").performTextInput("l")
            onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
            waitForIdle()
            onNodeWithContentDescription("Clear text").performClick()
            waitForIdle()
            onNodeWithContentDescription("Region, Europe").assertIsDisplayed()
        },
    ) { Shown() }

    @Test
    fun `a search without a match says so`() = screen.capture(
        "rankings-search-nothing",
        interact = {
            onNodeWithContentDescription("Search teams").performClick()
            waitForIdle()
            onNodeWithContentDescription("Search teams").performTextInput("sentinels")
            waitForIdle()
            onNodeWithText("No team called “sentinels” here").assertIsDisplayed()
        },
    ) { Shown() }

    @Test
    fun `players by rating`() = screen.capture(
        "rankings-players", interact = { onNodeWithText("Players").performClick() },
    ) { Shown() }

    @Test
    fun `players at the largest text size`() = screen.capture("rankings-players-large", isDark = false, fontScale = 2f) {
        Shown(board = RankingsBoard.Players)
    }

    @Test
    @Config(qualifiers = OpenFold)
    fun `players in a narrow pane`() = screen.capture("rankings-players-fold") {
        CompositionLocalProvider(LocalPane provides Pane(0.dp, 330.dp, isList = true)) {
            Box(Modifier.width(330.dp).fillMaxHeight()) { Shown(board = RankingsBoard.Players) }
        }
    }

    @Test
    fun `all of a player’s numbers, and the way to their page`() = screen.capture(
        "rankings-player",
        interact = {
            onNodeWithContentDescription(players.stats.first().accessibilitySummary).performClick()
            waitForIdle()
            onNodeWithText("See player").assertIsDisplayed()
        },
    ) { Shown(board = RankingsBoard.Players) }

    @Test
    fun `the list keeps its place under a page but not between visits`() {
        val navigator = Navigator().apply { select(FlankTab.Rankings) }
        screen.capture("rankings-visits") {
            FlankShell(navigator, LocalWindowLayout.current, { if (it == FlankTab.Rankings) Shown() }, {})
        }
        fun navigate(change: Navigator.() -> Unit) {
            screen.runOnUiThread { navigator.change() }
            screen.waitForIdle()
        }
        fun assertShows(place: Int) = screen.onNodeWithContentDescription(ranked[place - 1].accessibilitySummary).assertIsDisplayed()

        screen.onNode(hasScrollToIndexAction()).performScrollToIndex(14)
        assertShows(place = 15)
        navigate { openFromList(ranked[14].page(isDark = true)) }
        navigate { back() }
        assertShows(place = 15)
        navigate { select(FlankTab.News) }
        navigate { select(FlankTab.Rankings) }
        assertShows(place = 1)
    }
}
