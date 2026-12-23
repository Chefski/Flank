package com.chefski.flank.design

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.chefski.flank.R
import kotlin.math.floor
import kotlin.math.roundToInt

/** The app's top-level places, in dock order. */
enum class FlankTab(val title: String, @DrawableRes internal val icon: Int, @DrawableRes internal val selectedIcon: Int) {
    Matches("Matches", R.drawable.ic_dock_matches, R.drawable.ic_dock_matches_on),
    Events("Events", R.drawable.ic_dock_events, R.drawable.ic_dock_events_on),
    /** Team rankings and player stats, switched inside the tab. */
    Rankings("Rankings", R.drawable.ic_dock_rankings, R.drawable.ic_dock_rankings_on),
    News("News", R.drawable.ic_dock_news, R.drawable.ic_dock_news_on),
    /** The magnifying glass has no filled variant; it gets heavier instead. */
    Search("Search", R.drawable.ic_dock_search, R.drawable.ic_search),
}

object DockMetrics {
    internal val ItemWidth = 58.dp
    internal val ItemHeight = 48.dp
    internal val Inset = 5.dp
    /** Between the dock and the navigation bar. */
    val BottomGap = 8.dp
    /** What the end of a scrolling screen needs to rest above the dock. */
    val Clearance = ItemHeight + Inset * 2 + BottomGap + 20.dp
}

/**
 * A capsule of icons floating above the bottom edge, or standing at the side. Tap one, or
 * slide a finger along the dock and let go on the one you want.
 *
 * @param onSelect Also called for the tab already showing, which means "scroll to the top".
 */
@Composable
fun FlankDock(selection: FlankTab, isVertical: Boolean, modifier: Modifier = Modifier, onSelect: (FlankTab) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val colors = Flank.colors
    /** The tab under a sliding finger. The screen changes on release, so passing over a tab doesn't load it. */
    var hovered by remember { mutableStateOf<FlankTab?>(null) }
    val bounces = remember { FlankTab.entries.associateWith { mutableIntStateOf(0) } }
    val highlighted = hovered ?: selection
    val pill by animateFloatAsState(highlighted.ordinal.toFloat(), Motion.select(), label = "pill")
    val currentSelection by rememberUpdatedState(selection)
    val select by rememberUpdatedState(onSelect)

    Box(
        modifier
            .then(
                if (colors.isDark) Modifier
                else Modifier.dropShadow(CircleShape, Shadow(18.dp, Color.Black.copy(alpha = 0.12f), offset = DpOffset(0.dp, 6.dp))),
            )
            .background(colors.raised, CircleShape)
            .padding(DockMetrics.Inset)
            .pointerInput(isVertical) {
                val length = (if (isVertical) DockMetrics.ItemHeight else DockMetrics.ItemWidth).toPx()
                val thickness = (if (isVertical) DockMetrics.ItemWidth else DockMetrics.ItemHeight).toPx()
                fun tabAt(position: Offset): FlankTab? {
                    val along = if (isVertical) position.y else position.x
                    val across = if (isVertical) position.x else position.y
                    // Nil once the finger has clearly left the dock, which calls the slide off.
                    if (across < -60.dp.toPx() || across > thickness + 60.dp.toPx()) return null
                    return FlankTab.entries[floor(along / length).toInt().coerceIn(0, FlankTab.entries.lastIndex)]
                }
                detectDragGestures(
                    onDragCancel = { hovered = null },
                    onDragEnd = {
                        val tab = hovered
                        if (tab != null && tab != currentSelection) {
                            bounces.getValue(tab).intValue++
                            select(tab)
                        }
                        hovered = null
                    },
                ) { change, _ ->
                    change.consume()
                    val tab = tabAt(change.position)
                    if (tab != hovered) {
                        if (tab != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        hovered = tab
                    }
                }
            }
            .selectableGroup(),
    ) {
        Box(
            Modifier
                .offset {
                    val step = if (isVertical) DockMetrics.ItemHeight else DockMetrics.ItemWidth
                    val moved = (step.toPx() * pill).roundToInt()
                    if (isVertical) IntOffset(0, moved) else IntOffset(moved, 0)
                }
                .size(DockMetrics.ItemWidth, DockMetrics.ItemHeight)
                .background(colors.surfaceStrong, CircleShape),
        )
        val items = @Composable {
            for (tab in FlankTab.entries) {
                DockItem(tab, highlighted == tab, selection == tab, bounces.getValue(tab).intValue) {
                    bounces.getValue(tab).intValue++
                    if (tab != selection) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onSelect(tab)
                }
            }
        }
        if (isVertical) Column { items() } else Row { items() }
    }
}

@Composable
private fun DockItem(tab: FlankTab, isHighlighted: Boolean, isSelected: Boolean, bounce: Int, onClick: () -> Unit) {
    val colors = Flank.colors
    val reduceMotion = LocalReduceMotion.current
    val fill by animateFloatAsState(if (isHighlighted) 1f else 0f, Motion.select(), label = "icon")
    val squash = remember { Animatable(0f) }
    LaunchedEffect(bounce) {
        if (bounce == 0 || reduceMotion) return@LaunchedEffect
        squash.animateTo(1f, Motion.press())
        squash.animateTo(0f, Motion.pop())
    }
    Box(
        Modifier
            .size(DockMetrics.ItemWidth, DockMetrics.ItemHeight)
            .pressableChoice(isSelected, Press.Icon, onClick = onClick)
            .semantics { contentDescription = tab.title },
        contentAlignment = Alignment.Center,
    ) {
        // Both variants stay in place and crossfade, so the shape fills in.
        Box(
            Modifier.graphicsLayer {
                transformOrigin = TransformOrigin(0.5f, 1f)
                scaleX = 1 + 0.14f * squash.value
                scaleY = 1 - 0.16f * squash.value
            },
        ) {
            FlankIcon(tab.icon, Modifier.graphicsLayer { alpha = 1 - fill.coerceIn(0f, 1f) }, 25.dp, colors.inkSoft)
            FlankIcon(tab.selectedIcon, Modifier.graphicsLayer { alpha = fill.coerceIn(0f, 1f) }, 25.dp, colors.ink)
        }
    }
}
