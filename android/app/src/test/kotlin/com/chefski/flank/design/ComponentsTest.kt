package com.chefski.flank.design

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.chefski.flank.Phone
import com.chefski.flank.R
import com.chefski.flank.capture
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = Phone)
class ComponentsTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a tray opens over its page`() = screen.capture(
        "design-tray",
        interact = { onNodeWithContentDescription("Region, Europe").performClick() },
    ) {
        val isOpen = remember { mutableStateOf(false) }
        ScreenScaffold("Rankings") {
            pinnedHeader { ChipPicker("Section", listOf("Overview", "Maps", "Roster"), "Maps", {}) { Text(it) } }
            item { SelectButton("Europe", "Region", Modifier.gutter()) { isOpen.value = true } }
            item { StatGrid(Modifier.gutter().padding(top = 12.dp)) { StatTile("103–61", "Record"); StatTile("63%", "Win rate"); StatTile("$1,401,150", "Won") } }
            items(12) { ListRow("Team $it", Modifier.gutter(), subtitle = "Country") }
        }
        Tray(isOpen.value, "Region", { isOpen.value = false }) {
            for (name in listOf("Europe", "Brazil", "Korea")) OptionRow(name, name == "Europe") {}
        }
    }

    @Test
    fun `everything still fits at the largest text size`() = screen.capture("design-large-text", isDark = false, fontScale = 2f) {
        DetailScreen("Team") {
            item { InfoRow("Record", "103–61", Modifier.gutter()) }
            item { SwitchRow("Match reminders", true, Modifier.gutter(), subtitle = "Before your favourite teams play") {} }
            item { StatGrid(Modifier.gutter()) { StatTile("103–61", "Record"); StatTile("63%", "Win rate") } }
            item { ListRow("Karmine Corp", Modifier.gutter(), subtitle = "France", trailing = { Text("18–17") }) }
            item { EmptyState(Illustration.Pencil, "Keep typing", message = "Two letters are enough to search.", actionTitle = "Try again") {} }
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-240dpi")
    fun `a wide page keeps lines short, and lets chips reach its sides`() = screen.capture("design-wide") {
        DetailScreen("Team", trailing = { CircleIconButton(R.drawable.ic_open, "Open") {} }) {
            item { Text("Sentinels", Modifier.gutter(), style = Type.title.bold) }
            pinnedHeader { ChipPicker("Section", List(16) { "Section $it" }, "Section 6", {}) { Text(it) } }
            items(8) { ListRow("Row $it", Modifier.gutter(), subtitle = "Subtitle", trailing = { Text("13–7") }) }
        }
    }
}
