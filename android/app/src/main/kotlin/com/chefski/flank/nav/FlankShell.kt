package com.chefski.flank.nav

import android.app.Activity
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEvent
import com.chefski.flank.design.DockMetrics
import com.chefski.flank.design.DockPlace
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankDock
import com.chefski.flank.design.FlankTab
import com.chefski.flank.design.LocalBack
import com.chefski.flank.design.LocalPane
import com.chefski.flank.design.LocalReduceMotion
import com.chefski.flank.design.LocalScrollToTop
import com.chefski.flank.design.LocalWindowLayout
import com.chefski.flank.design.Motion
import com.chefski.flank.design.Pane
import com.chefski.flank.design.WindowLayout
import com.chefski.flank.design.rememberWindowLayout

/** Lets a card travel between a list and the page it opens. Null outside the app's shell. */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransition = compositionLocalOf<SharedTransitionScope?> { null }

/** The whole app: the lists of the tabs, the pages opened from them, and the dock. */
@Composable
fun FlankShell(navigator: Navigator, activity: Activity) {
    FlankShell(navigator, rememberWindowLayout(activity), { TabList(it) }, { OpenedPageContent(it) })
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun FlankShell(
    navigator: Navigator,
    layout: WindowLayout,
    list: @Composable (FlankTab) -> Unit,
    page: @Composable (Page) -> Unit,
) {
    // Every tab keeps its lists and pages while another one is showing.
    val entries = FlankTab.entries.associateWith { tab ->
        key(tab) { rememberEntries(navigator, tab, layout, list, page) }
    }
    val strip = if (layout.dock == DockPlace.Side) WindowLayout.DockStrip else 0.dp

    CompositionLocalProvider(LocalWindowLayout provides layout, LocalPane provides Pane(strip, layout.width - strip, isList = false)) {
        Box(Modifier.fillMaxSize().background(Flank.colors.canvas)) {
            SharedTransitionLayout {
                CompositionLocalProvider(LocalSharedTransition provides this) {
                    val tab = navigator.tab
                    key(tab) {
                        NavDisplay(
                            entries = entries.getValue(tab),
                            modifier = Modifier.fillMaxSize().padding(start = if (layout.isSplit) 0.dp else strip),
                            sceneStrategies = remember(tab, layout) { listOf(ListPageStrategy(tab, layout)) },
                            transitionSpec = { PageTransitions.push() },
                            popTransitionSpec = { PageTransitions.pop() },
                            predictivePopTransitionSpec = { edge -> PageTransitions.back(edge == NavigationEvent.EDGE_RIGHT) },
                            onBack = navigator::back,
                        )
                    }
                }
            }
            Dock(navigator, layout, Modifier.align(Alignment.BottomStart))
        }
    }
}

@Composable
private fun rememberEntries(
    navigator: Navigator,
    tab: FlankTab,
    layout: WindowLayout,
    list: @Composable (FlankTab) -> Unit,
    page: @Composable (Page) -> Unit,
): List<NavEntry<Place>> {
    val pages = navigator.pages(tab)
    val places = listOf<Place>(Place.List(tab)) + pages.map { Place.Opened(it) }
    return rememberDecoratedNavEntries(
        places,
        listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
    ) { place ->
        when (place) {
            is Place.List -> NavEntry(place, "list-$tab") {
                val current = LocalWindowLayout.current
                CompositionLocalProvider(
                    LocalOpen provides navigator::openFromList,
                    LocalScrollToTop provides navigator.scrollToTop(tab),
                    LocalPageBeside provides if (current.isSplit) navigator.pages(tab).firstOrNull()?.page else null,
                    LocalTabVisit provides navigator.visit,
                ) { list(tab) }
            }
            is Place.Opened -> NavEntry(place, "${place.page.page.id}-${place.page.serial}") {
                val current = LocalWindowLayout.current
                // The page next to the list has nothing before it to go back to.
                val isBesideList = current.isSplit && navigator.pages(tab).firstOrNull() == place.page
                CompositionLocalProvider(
                    LocalOpen provides navigator::open,
                    LocalBack provides if (isBesideList) null else navigator::back,
                ) { page(place.page.page) }
            }
        }
    }
}

@Composable
private fun Dock(navigator: Navigator, layout: WindowLayout, modifier: Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val isKeyboardUp = WindowInsets.isImeVisible
    val isHidden = isKeyboardUp || (!layout.isSplit && navigator.pages(navigator.tab).isNotEmpty())
    val away by animateFloatAsState(if (isHidden) 1f else 0f, if (reduceMotion) Motion.reduced() else Motion.move(), label = "dock")
    val isVertical = layout.dock == DockPlace.Side

    Box(
        modifier.then(
            if (isVertical) {
                Modifier
                    .width(WindowLayout.DockStrip)
                    .fillMaxHeight()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
            } else {
                Modifier.width(layout.listWidth ?: layout.width).navigationBarsPadding().padding(bottom = DockMetrics.BottomGap)
            },
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (away < 0.99f) {
            FlankDock(
                navigator.tab,
                isVertical,
                Modifier
                    .graphicsLayer {
                        if (reduceMotion) {
                            alpha = 1 - away
                        } else if (isVertical) {
                            translationX = -away * (size.width + 60.dp.toPx())
                        } else {
                            // Far enough to clear the bottom edge and the shadow.
                            translationY = away * (size.height + 90.dp.toPx())
                        }
                    }
                    .then(if (isHidden) Modifier.semantics { hideFromAccessibility() } else Modifier),
                onSelect = { if (!isHidden) navigator.select(it) },
            )
        }
    }
}
