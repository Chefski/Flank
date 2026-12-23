package com.chefski.flank.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import com.chefski.flank.design.FlankTab
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** An opened page. The serial tells two visits to the same page apart, each with its own state. */
@Serializable
data class OpenedPage(val page: Page, val serial: Int)

/** Where the app is: a tab, and for every tab the pages opened from its list, oldest first. */
@Stable
class Navigator private constructor(state: SavedState) {
    constructor() : this(SavedState(FlankTab.Matches, emptyMap(), 0))

    var tab by mutableStateOf(state.tab)
        private set
    /** Counts the times another tab was picked. See [LocalTabVisit]. */
    var visit by mutableIntStateOf(state.visit)
        private set
    private val pages: Map<FlankTab, SnapshotStateList<OpenedPage>> =
        FlankTab.entries.associateWith { mutableStateListOf(*state.pages[it].orEmpty().toTypedArray()) }
    private var serial = state.serial

    private val scrollRequests = FlankTab.entries.associateWith {
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }

    /** The pages opened in a tab, its list not included. */
    fun pages(tab: FlankTab): List<OpenedPage> = pages.getValue(tab)

    /** Emits when a tab's list should go back to its top. */
    fun scrollToTop(tab: FlankTab): SharedFlow<Unit> = scrollRequests.getValue(tab)

    /** Tapping the tab that is showing goes back to its list, then to the top of that. */
    fun select(tab: FlankTab, keepsPages: Boolean = false) {
        if (tab != this.tab) {
            this.tab = tab
            visit++
        } else if (!keepsPages && pages(tab).isNotEmpty()) {
            pages.getValue(tab).clear()
        } else {
            scrollRequests.getValue(tab).tryEmit(Unit)
        }
    }

    /** Opens a page on top of the current one. */
    fun open(page: Page) {
        val stack = pages.getValue(tab)
        // A second tap while the page is still coming in.
        if (stack.lastOrNull()?.page?.id == page.id) return
        stack += OpenedPage(page, ++serial)
    }

    /** Opens a page from a tab's list, taking the place of what was open beside it. */
    fun openFromList(page: Page) {
        val stack = pages.getValue(tab)
        if (stack.size == 1 && stack[0].page.id == page.id) return
        val opened = OpenedPage(page, ++serial)
        if (stack.isEmpty()) {
            stack += opened
        } else {
            stack[0] = opened
            stack.removeRange(1, stack.size)
        }
    }

    /** Opens a page from outside the app, such as a tapped reminder or widget. */
    fun openFromOutside(page: Page) {
        tab = FlankTab.Matches
        pages.getValue(tab).clear()
        pages.getValue(tab) += OpenedPage(page, ++serial)
    }

    fun back() {
        pages.getValue(tab).removeLastOrNull()
    }

    @Serializable
    private data class SavedState(val tab: FlankTab, val pages: Map<FlankTab, List<OpenedPage>>, val serial: Int, val visit: Int = 0)

    companion object {
        val Saver = Saver<Navigator, String>(
            save = { Json.encodeToString(SavedState(it.tab, it.pages.mapValues { (_, stack) -> stack.toList() }, it.serial, it.visit)) },
            // After an update the saved pages may not be readable any more; start over then.
            restore = { saved -> runCatching { Navigator(Json.decodeFromString<SavedState>(saved)) }.getOrDefault(Navigator()) },
        )
    }
}

@Composable
fun rememberNavigator(): Navigator = rememberSaveable(saver = Navigator.Saver) { Navigator() }

/** Opens a page from wherever this is: beside or on top of a list, or on top of a page. */
val LocalOpen = staticCompositionLocalOf<(Page) -> Unit> { {} }

/** The page next to the list, so that the list can mark its row. Null where there is only one pane. */
val LocalPageBeside = androidx.compose.runtime.compositionLocalOf<Page?> { null }

/** Another number each time a tab is opened from the dock, and the same one when a page in it closes. */
val LocalTabVisit = androidx.compose.runtime.compositionLocalOf { 0 }
