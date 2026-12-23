package com.chefski.flank.events

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.chefski.flank.Phone
import com.chefski.flank.ScreenRule
import com.chefski.flank.apiAnswer
import com.chefski.flank.capture
import com.chefski.flank.data.model.EventsSegment
import com.chefski.flank.data.model.V3EventSummary
import com.chefski.flank.data.model.V3PageMeta
import com.chefski.flank.data.model.V3Response
import com.chefski.flank.data.store.EventListState
import com.chefski.flank.data.store.ListLoadState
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
class EventsPageTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    private val upcoming = events("events_upcoming")
    private val completed = events("events_completed").copy(canLoadMore = true)

    private fun events(name: String) =
        EventListState(apiAnswer<V3Response<List<V3EventSummary>, V3PageMeta>>(name).data, ListLoadState.Loaded, hasLoaded = true)

    private fun ScreenRule.captureEvents(
        name: String,
        segment: EventsSegment = EventsSegment.Ongoing,
        list: EventListState = upcoming,
        live: EventListState = EventListState(),
        isDark: Boolean = true,
        fontScale: Float = 1f,
        onRefresh: () -> Unit = {},
        interact: ScreenRule.() -> Unit = {},
    ) = capture(name, isDark, fontScale, interact = interact) {
        var shown by remember { mutableStateOf(segment) }
        EventsPage(shown, list, live, { shown = it }, { onRefresh() }, {})
    }

    @Test
    fun `an event with a match on leads the ongoing ones`() {
        val live = EventListState(upcoming.events.filter { it.id == 3154 }, ListLoadState.Loaded, hasLoaded = true)
        screen.captureEvents("events-ongoing", live = live) {
            onNodeWithContentDescription("EVC 2026: Elite UK League, Live", substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun `upcoming events say when they start`() = screen.captureEvents("events-upcoming", EventsSegment.Upcoming, isDark = false)

    @Test
    fun `a failed refresh keeps the saved events`() = screen.captureEvents(
        "events-completed", EventsSegment.Completed, completed.copy(loadState = ListLoadState.ShowingSaved("The server is down.", isOffline = false)),
    )

    @Test
    fun `events are readable at the largest text size`() = screen.captureEvents("events-large-text", isDark = false, fontScale = 2f)

    @Test
    fun `events load behind placeholders`() =
        screen.captureEvents("events-loading", list = EventListState(loadState = ListLoadState.Loading))

    @Test
    fun `a segment without events says so`() =
        screen.captureEvents("events-empty", EventsSegment.Upcoming, EventListState(loadState = ListLoadState.Empty, hasLoaded = true))

    @Test
    fun `events that did not load can be asked for again`() {
        var refreshes = 0
        screen.captureEvents(
            "events-failed",
            list = EventListState(loadState = ListLoadState.Failed("Check your connection.", retryable = true)),
            onRefresh = { refreshes++ },
        ) { onNodeWithText("Try again").performClick() }
        assertEquals(1, refreshes)
    }

    @Test
    fun `the tab says so when it cannot reach the server`() = screen.capture(
        "events-unreachable",
        interact = { waitUntil(5_000) { onAllNodesWithText("Events unavailable").fetchSemanticsNodes().isNotEmpty() } },
    ) { EventsScreen() }
}
