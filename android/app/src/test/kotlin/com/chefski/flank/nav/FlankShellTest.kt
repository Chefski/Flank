package com.chefski.flank.nav

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.chefski.flank.OpenFold
import com.chefski.flank.design.DetailScreen
import com.chefski.flank.design.FlankTab
import com.chefski.flank.design.FlankTheme
import com.chefski.flank.design.Fold
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.Press
import com.chefski.flank.design.ScreenScaffold
import com.chefski.flank.design.WindowLayout
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pressable
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = OpenFold)
class FlankShellTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    private val navigator = Navigator()
    private val closed = WindowLayout.of(412.dp, 883.dp, null)
    private val opened = WindowLayout.of(852.dp, 883.dp, Fold(DpRect(426.dp, 0.dp, 426.dp, 883.dp), isVertical = true, isBent = false))
    private var layout by mutableStateOf(closed)

    @Before
    fun showShell() = screen.setContent {
        FlankTheme {
            FlankShell(
                navigator, layout,
                list = { tab ->
                    val open = LocalOpen.current
                    ScreenScaffold(tab.title) {
                        items(3) { index ->
                            ListRow("$tab row $index", Modifier.gutter().pressable(Press.Row) { open(Page.Match(index)) })
                        }
                    }
                },
                page = { page ->
                    var taps by rememberSaveable { mutableStateOf(0) }
                    DetailScreen(page.id) { item { Text("${page.id} tapped $taps", Modifier.gutter().pressable { taps++ }) } }
                },
            )
        }
    }

    private fun isGone(text: String) = screen.onAllNodesWithText(text).assertCountEquals(0)

    @Test
    fun `on a phone a page covers the list, and back returns to it`() {
        screen.onNodeWithText("Matches row 1").performClick()
        screen.onNodeWithText("match-1 tapped 0").assertIsDisplayed()
        isGone("Matches row 1")
        screen.onNodeWithContentDescription("Back").performClick()
        screen.onNodeWithText("Matches row 1").assertIsDisplayed()
    }

    @Test
    fun `on an open foldable the page is next to the list`() {
        layout = opened
        screen.onNodeWithText("No match open").assertIsDisplayed()
        screen.onNodeWithText("Matches row 1").performClick()
        screen.onNodeWithText("match-1 tapped 0").assertIsDisplayed()
        screen.onNodeWithText("Matches row 2").performClick()
        screen.onNodeWithText("match-2 tapped 0").assertIsDisplayed()
        isGone("match-1 tapped 0")
        screen.onAllNodesWithText("Matches row 2").assertCountEquals(1)
    }

    @Test
    fun `folding and opening the phone keeps the page as it was`() {
        layout = opened
        screen.onNodeWithText("Matches row 1").performClick()
        screen.onNodeWithText("match-1 tapped 0").performClick()
        layout = closed
        screen.onNodeWithText("match-1 tapped 1").assertIsDisplayed()
        isGone("Matches row 1")
        layout = opened
        screen.onNodeWithText("match-1 tapped 1").assertIsDisplayed()
        screen.onNodeWithText("Matches row 1").assertIsDisplayed()
    }

    @Test
    fun `every tab comes back as it was left`() {
        screen.onNodeWithText("Matches row 1").performClick()
        screen.onNodeWithText("match-1 tapped 0").performClick()
        screen.runOnIdle { navigator.select(FlankTab.News) }
        screen.onNodeWithText("News row 0").assertIsDisplayed()
        screen.runOnIdle { navigator.select(FlankTab.Matches) }
        screen.onNodeWithText("match-1 tapped 1").assertIsDisplayed()
    }

    @Test
    fun `every tab fits beside a very low window`() {
        layout = WindowLayout.of(700.dp, 200.dp, null)
        for (tab in FlankTab.entries) {
            screen.onNodeWithContentDescription(tab.title).performClick()
            screen.onNodeWithText("$tab row 0").assertIsDisplayed()
        }
    }

    @Test
    fun `the system's back closes the page beside the list`() {
        layout = opened
        screen.onNodeWithText("Matches row 1").performClick()
        screen.waitForIdle()
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        screen.onNodeWithText("No match open").assertIsDisplayed()
    }
}
