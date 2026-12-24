package com.chefski.flank.nav

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import com.chefski.flank.design.DockPlace
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankTab
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.LocalPane
import com.chefski.flank.design.LocalWindowLayout
import com.chefski.flank.design.Motion
import com.chefski.flank.design.Pane
import com.chefski.flank.design.WindowLayout

/** A tab's list, or a page opened from it. */
internal sealed interface Place {
    data class List(val tab: FlankTab) : Place
    data class Opened(val page: OpenedPage) : Place
}

/** Puts a tab's list and the page opened last next to each other, where there is room for both. */
internal class ListPageStrategy(private val tab: FlankTab, private val layout: WindowLayout) : SceneStrategy<Place> {
    override fun SceneStrategyScope<Place>.calculateScene(entries: List<NavEntry<Place>>): Scene<Place>? {
        if (!layout.isSplit) return null
        return ListPageScene(tab, list = entries.first(), page = entries.drop(1).lastOrNull(), previousEntries = entries.dropLast(1))
    }
}

private data class ListPageScene(
    val tab: FlankTab,
    val list: NavEntry<Place>,
    val page: NavEntry<Place>?,
    override val previousEntries: List<NavEntry<Place>>,
) : Scene<Place> {
    override val key: Any get() = tab
    override val entries: List<NavEntry<Place>> = listOfNotNull(list, page)
    override val content: @Composable () -> Unit = {
        val layout = LocalWindowLayout.current
        val listWidth = layout.listWidth ?: layout.width
        val pageStart = listWidth + layout.paneGap
        Row(Modifier.fillMaxSize().background(Flank.colors.canvas)) {
            val strip = if (layout.dock == DockPlace.Side) WindowLayout.DockStrip else 0.dp
            Box(
                Modifier
                    .width(listWidth)
                    .fillMaxHeight()
                    .padding(start = strip)
                    .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.End)),
            ) {
                CompositionLocalProvider(LocalPane provides Pane(strip, listWidth - strip, isList = true)) { list.Content() }
            }
            if (layout.paneGap > 0.dp) Spacer(Modifier.width(layout.paneGap))
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)),
            ) {
                CompositionLocalProvider(LocalPane provides Pane(pageStart, layout.width - pageStart, isList = false)) {
                    val depth = previousEntries.size
                    AnimatedContent(
                        targetState = PageInPane(page, depth),
                        contentKey = { it.entry?.contentKey },
                        transitionSpec = {
                            when {
                                // From the list, a page replaces another in its place.
                                targetState.depth <= 1 && initialState.depth <= 1 ->
                                    (fadeIn(Motion.settle(60)) + scaleIn(Motion.move(), 0.985f)) togetherWith fadeOut(Motion.leave())
                                targetState.depth >= initialState.depth -> PageTransitions.push()
                                else -> PageTransitions.pop()
                            } using SizeTransform(clip = false) { _, _ -> tween(0) }
                        },
                        label = "page",
                    ) { shown ->
                        if (shown.entry != null) shown.entry.Content() else NothingOpen(tab)
                    }
                }
            }
        }
    }
}

private data class PageInPane(val entry: NavEntry<Place>?, val depth: Int)

/** The other half of the display before anything has been opened. */
@Composable
private fun NothingOpen(tab: FlankTab) {
    Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        when (tab) {
            FlankTab.Matches -> EmptyState(Illustration.Calendar, "No match open", message = "Pick one from the list.")
            FlankTab.Events -> EmptyState(Illustration.Trophy, "No event open", message = "Pick one from the list.")
            FlankTab.Rankings -> EmptyState(Illustration.Chart, "No profile open", message = "Pick a team or a player.")
            FlankTab.News -> EmptyState(Illustration.Newspaper, "No story open", message = "Pick one from the list.")
            FlankTab.Search -> EmptyState(Illustration.Magnifier, "Nothing open", message = "Pick a result from the list.")
        }
    }
}

/** How pages come and go on top of one another. */
internal object PageTransitions {
    fun push(): ContentTransform =
        (slideInHorizontally(Motion.move()) { it / 5 } + fadeIn(tween(160))) togetherWith
            (slideOutHorizontally(Motion.move()) { -it / 12 } + fadeOut(tween(160)))

    fun pop(): ContentTransform =
        (slideInHorizontally(Motion.move()) { -it / 12 } + fadeIn(tween(160))) togetherWith
            (slideOutHorizontally(Motion.move()) { it / 5 } + fadeOut(tween(140)))

    /** Follows the finger of a back gesture: the page shrinks and moves off towards the edge it came from. */
    fun back(fromRight: Boolean): ContentTransform =
        (fadeIn(tween(220, 60)) + scaleIn(tween(300), 0.96f)) togetherWith
            (scaleOut(tween(300), 0.88f, TransformOrigin(if (fromRight) 0.15f else 0.85f, 0.5f)) +
                slideOutHorizontally(tween(300)) { if (fromRight) -it / 6 else it / 6 } + fadeOut(tween(180, 120)))
}
