package com.chefski.flank.events

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import com.chefski.flank.OpenFold
import com.chefski.flank.Phone
import com.chefski.flank.ScreenRule
import com.chefski.flank.apiAnswer
import com.chefski.flank.capture
import com.chefski.flank.data.model.V3EntityMeta
import com.chefski.flank.data.model.V3EventDetail
import com.chefski.flank.data.model.V3EventStatsData
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchListMeta
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.model.V3Response
import com.chefski.flank.data.store.EventDetailState
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.design.LocalLogos
import com.chefski.flank.design.LocalPane
import com.chefski.flank.design.LogoLibrary
import com.chefski.flank.design.Pane
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = Phone)
class EventPageTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<Page>()

    private fun detail(name: String) = apiAnswer<V3Response<V3EventDetail, V3EntityMeta>>(name).data
    private fun matches(name: String) = apiAnswer<V3Response<List<V3Match>, V3MatchListMeta>>(name).data

    private fun loaded(detail: V3EventDetail, matches: List<V3Match>) =
        EventDetailState(detail, ListLoadState.Loaded, matches = matches, matchesState = ListLoadState.Loaded)

    /** An event that is over. */
    private val finished = loaded(detail("event"), matches("event_matches")).copy(
        stats = apiAnswer<V3Response<V3EventStatsData, V3EntityMeta>>("event_stats").data.players,
        statsState = ListLoadState.Loaded,
    )

    /** One in its last days: a match is on, and most have been played. */
    private val ongoing = loaded(detail("event_ongoing"), matches("event_ongoing_matches"))

    private fun ScreenRule.captureEvent(
        name: String,
        state: EventDetailState,
        section: EventSection = EventSection.Overview,
        isDark: Boolean = true,
        fontScale: Float = 1f,
        hidesResults: Boolean = false,
        stage: String? = null,
        paneWidth: Dp? = null,
        interact: ScreenRule.() -> Unit = {},
    ) = capture(name, isDark, fontScale, interact = interact) {
        var shown by remember { mutableStateOf(section) }
        var picked by remember { mutableStateOf(stage) }
        var isHidden by remember { mutableStateOf(hidesResults) }
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val logos = remember { LogoLibrary(context, SingletonImageLoader.get(context), scope) }
        val pane = if (paneWidth == null) LocalPane.current else Pane(0.dp, paneWidth, isList = false)
        CompositionLocalProvider(LocalPane provides pane, LocalLogos provides logos, LocalOpen provides { opened += it }) {
            Box(if (paneWidth == null) Modifier else Modifier.width(paneWidth)) {
                EventPage(
                    Page.Event(1, state.detail?.name ?: "Valorant Champions 2025"),
                    state,
                    shown,
                    { shown = it },
                    picked,
                    { picked = it },
                    isHidden,
                    { isHidden = false },
                    {},
                )
            }
        }
    }

    private fun ScreenRule.scrollTo(text: String) {
        onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text))
    }

    // MARK: Overview

    @Test
    fun `an event that is over celebrates its winner`() = screen.captureEvent("event-overview", finished) {
        onNodeWithText("Winner").performClick()
        assertEquals(listOf(Page.Team(1034, "NRG", "https://owcdn.net/img/6610f026c1a9e.png")), opened)
    }

    @Test
    fun `an event that is on leads with its matches`() = screen.captureEvent("event-overview-ongoing", ongoing, isDark = false) {
        onNodeWithContentDescription("Add to calendar").assertIsDisplayed()
    }

    @Test
    fun `placements keep the teams to themselves without spoilers`() =
        screen.captureEvent("event-overview-hidden", finished, hidesResults = true) { onNodeWithText("Show teams").assertIsDisplayed() }

    @Test
    fun `the overview is readable at the largest text size`() = screen.captureEvent("event-overview-large-text", finished, isDark = false, fontScale = 2f)

    @Test
    @Config(qualifiers = OpenFold)
    fun `the overview fits half of an open foldable`() {
        val prizes = finished.detail?.prizes.orEmpty()
        val longName = prizes.mapIndexed { index, prize -> if (index == 0) prize.copy(team = prize.team?.copy(name = "EDward Gaming")) else prize }
        screen.captureEvent("event-overview-half", finished.copy(detail = finished.detail?.copy(prizes = longName)), paneWidth = 340.dp)
    }

    @Test
    fun `the word next to a heading takes a whole finger`() =
        screen.captureEvent("event-section-action", ongoing) {
            onNodeWithText("All matches").performTouchInput { click(bottomCenter + Offset(0f, 8.dp.toPx())) }
            waitForIdle()
            onNodeWithText("Results").assertIsDisplayed()
        }

    @Test
    fun `the end of the overview`() = screen.captureEvent("event-overview-end", ongoing, isDark = false) { scrollTo("About") }

    @Test
    fun `the event loads behind placeholders`() =
        screen.captureEvent("event-loading", EventDetailState(detailState = ListLoadState.Loading))

    @Test
    fun `how teams qualified is in a tray`() =
        screen.captureEvent("event-qualification", loaded(detail("event_four_brackets"), emptyList())) {
            scrollTo("Teams")
            onNodeWithText("How they qualified").performClick()
        }

    @Test
    fun `a failed refresh keeps the saved event`() = screen.captureEvent(
        "event-saved", finished.copy(detailState = ListLoadState.ShowingSaved("You’re offline.", isOffline = true)),
    )

    @Test
    fun `an event that did not load says why`() =
        screen.captureEvent("event-failed", EventDetailState(detailState = ListLoadState.Failed("Check your connection.", retryable = true)))

    @Test
    fun `the page says so when it cannot reach the server`() = screen.capture(
        "event-unreachable",
        interact = { waitUntil(5_000) { onAllNodesWithText("Event unavailable").fetchSemanticsNodes().isNotEmpty() } },
    ) { EventScreen(Page.Event(2283, "Valorant Champions 2025")) }

    // MARK: Stages

    @Test
    fun `a bracket opens on its last round once it is over`() = screen.captureEvent("event-bracket", finished, EventSection.Stages) {
        onNodeWithText("Grand Final").assertIsDisplayed()
    }

    @Test
    fun `picking a round shows its matches`() = screen.captureEvent("event-bracket-round", finished, EventSection.Stages, isDark = false) {
        onNodeWithText("Upper Quarterfinals").performScrollTo().performClick()
    }

    @Test
    @Config(qualifiers = "w1100dp-h800dp-320dpi")
    fun `a wide page shows two rounds next to each other`() =
        screen.captureEvent("event-bracket-wide", finished, EventSection.Stages) {
            onNodeWithText("Upper Quarterfinals").performScrollTo().performClick()
        }

    @Test
    fun `small brackets share one round picker`() =
        screen.captureEvent("event-brackets", finished.copy(detail = detail("event_four_brackets")), EventSection.Stages)

    @Test
    fun `groups show who goes on`() =
        screen.captureEvent("event-groups", loaded(detail("event_group_stage"), emptyList()), EventSection.Stages)

    @Test
    fun `groups are readable at the largest text size`() = screen.captureEvent(
        "event-groups-large-text", loaded(detail("event_group_stage"), emptyList()), EventSection.Stages, isDark = false, fontScale = 2f,
    )

    @Test
    fun `a team in a group has its numbers in a tray`() =
        screen.captureEvent("event-standing", loaded(detail("event_group_stage"), emptyList()), EventSection.Stages) {
            onNodeWithContentDescription("1, Trigon Titans", substring = true).performClick()
            // VLR.GG's table says the same as the group under another name.
            onNodeWithText("Round difference").assertIsDisplayed()
            onNodeWithText("Rec").assertDoesNotExist()
        }

    @Test
    fun `stages are picked in a tray`() = screen.captureEvent("event-stage-tray", finished, EventSection.Stages) {
        onNodeWithContentDescription("Stage, Playoffs").performClick()
    }

    @Test
    fun `standings and brackets are hidden without spoilers`() =
        screen.captureEvent("event-stages-hidden", finished, EventSection.Stages, hidesResults = true)

    // MARK: Matches

    @Test
    fun `an event that is over lists its latest results first`() = screen.captureEvent("event-matches", finished, EventSection.Matches)

    @Test
    fun `results have a tab of their own while there is more to play`() =
        screen.captureEvent("event-matches-ongoing", ongoing, EventSection.Matches, isDark = false) { onNodeWithText("Results").performClick() }

    @Test
    fun `matches are readable at the largest text size`() =
        screen.captureEvent("event-matches-large-text", ongoing, EventSection.Matches, isDark = false, fontScale = 2f) { scrollTo("Upcoming") }

    @Test
    fun `live matches come before the days`() {
        val some = ongoing.matches.mapIndexed { index, match -> if (index % 3 == 0) match.copy(status = V3MatchStatus.Scheduled) else match }
        screen.captureEvent("event-matches-live", ongoing.copy(matches = some), EventSection.Matches)
    }

    // MARK: Stats

    @Test
    fun `players are listed best first`() = screen.captureEvent("event-stats", finished, EventSection.Stats)

    @Test
    fun `players are readable at the largest text size`() =
        screen.captureEvent("event-stats-large-text", finished, EventSection.Stats, isDark = false, fontScale = 2f) { scrollTo("20 players") }

    @Test
    fun `a player has all numbers in a tray`() = screen.captureEvent("event-player", finished, EventSection.Stats, isDark = false) {
        onNodeWithContentDescription("1, aspas", substring = true).performClick()
    }

    @Test
    fun `the number to sort by is picked in a tray`() = screen.captureEvent("event-stats-sort", finished, EventSection.Stats) {
        onNodeWithContentDescription("Sort by, Rating").performClick()
    }

    // MARK: Moving between sections

    @Test
    fun `the tabs stay where they are when a short section follows a long one`() =
        screen.captureEvent("event-switch", finished, EventSection.Matches) {
            scrollTo("Friday, 12 September 2025")
            val before = onNodeWithText("Matches").getBoundsInRoot().top
            onNodeWithText("Stages").performClick()
            waitForIdle()
            assertEquals(before.value, onNodeWithText("Stages").getBoundsInRoot().top.value, 1f)
        }
}
