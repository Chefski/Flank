package com.chefski.flank.replay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.chefski.flank.LocalGraph
import com.chefski.flank.Phone
import com.chefski.flank.apiAnswer
import com.chefski.flank.capture
import com.chefski.flank.data.model.MatchReplay
import com.chefski.flank.data.store.MatchReplayState
import com.chefski.flank.data.store.RefreshFailure
import com.chefski.flank.design.Fold
import com.chefski.flank.design.LocalPane
import com.chefski.flank.design.LocalWindowLayout
import com.chefski.flank.design.Pane
import com.chefski.flank.design.WindowLayout
import kotlinx.serialization.Serializable
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = Phone)
class ReplayPageTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    @Serializable private class Answer(val data: Segments)
    @Serializable private class Segments(val segments: List<MatchReplay>)

    private val replay = apiAnswer<Answer>("logs").data.segments.single()

    @Test
    fun `the timeline moves the map to another moment`() {
        screen.capture("replay", interact = {
            onNodeWithContentDescription("Round timeline").performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
        }) { ReplayPage(MatchReplayState.Loaded(replay), null, 0, initialRound = 2) {} }
        val moment = replay.rounds[1].events[3]
        screen.onAllNodesWithContentDescription("Map positions at ${moment.time}", substring = true).assertCountEquals(1)
    }

    @Test
    @Config(qualifiers = "w883dp-h852dp-390dpi")
    fun `half open, the map is above the fold and the rest below`() = screen.capture(
        "replay-tabletop", interact = { onNodeWithText("Offline — showing saved replay").assertIsDisplayed() },
    ) {
        val fold = Fold(DpRect(0.dp, 426.dp, 883.dp, 426.dp), isVertical = false, isBent = true)
        CompositionLocalProvider(
            LocalWindowLayout provides WindowLayout.of(883.dp, 852.dp, fold),
            LocalPane provides Pane(0.dp, 883.dp, isList = false),
        ) {
            val failure = RefreshFailure("Check your connection and try again.", isOffline = true)
            ReplayPage(MatchReplayState.Loaded(replay, failure), null, 0, initialRound = 2) {}
        }
    }

    @Test
    fun `spoiler-free mode hides a replay that is already open`() = screen.capture(
        "replay-hidden",
        interact = {
            onNodeWithText("Show replay").performClick()
            onNodeWithText("Show replay").assertDoesNotExist()
        },
    ) {
        val graph = LocalGraph.current
        remember { graph.spoilers.apply { setOn(true) } }
        ReplayScreen(1, 2, initialRound = null)
    }

    @Test
    fun `nothing published yet`() = screen.capture("replay-empty", isDark = false) {
        ReplayPage(MatchReplayState.Empty, null, 0, initialRound = null) {}
    }
}
