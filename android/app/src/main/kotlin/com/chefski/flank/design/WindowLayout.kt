package com.chefski.flank.design

import android.app.Activity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker

// How the app fills its window: one page at a time, or a list with its open page beside it.
// Screens get this from the scaffolds; they don't check for the device or its orientation.

/** The fold of the display, in the window's coordinates. */
@Immutable
data class Fold(
    val bounds: DpRect,
    /** Runs from top to bottom, so there is a left and a right half. */
    val isVertical: Boolean,
    /** Half-open, like a book or a laptop. Nothing should lie across the fold then. */
    val isBent: Boolean,
)

enum class DockPlace {
    /** Floating above the bottom edge. */
    Bottom,
    /** Standing in a strip at the side, in windows too short for bars above and below. */
    Side,
}

@Immutable
data class WindowLayout(
    val width: Dp,
    val height: Dp,
    /** The list's share of the width, dock strip included. Null where one page fills the window. */
    val listWidth: Dp?,
    /** What the fold takes away between the list and its open page. */
    val paneGap: Dp,
    val dock: DockPlace,
    val fold: Fold?,
) {
    /** Whether a list has its open page next to it. */
    val isSplit: Boolean get() = listWidth != null

    /** Where a half-open phone standing like a laptop bends, from the top of the window. */
    val tabletopFold: DpRect? get() = fold?.takeIf { it.isBent && !it.isVertical }?.bounds

    companion object {
        /** Too short for a title, a list and a dock above one another. */
        private val ShortHeight = 480.dp
        /** Room for a list and a page that are each about as wide as a phone. */
        private val SplitWidth = 720.dp
        /** What each half of an open foldable needs to hold a list or a page of its own. */
        private val HalfWidth = 330.dp
        val DockStrip = 76.dp

        fun of(width: Dp, height: Dp, fold: Fold?): WindowLayout {
            val dock = if (height < ShortHeight) DockPlace.Side else DockPlace.Bottom
            val strip = if (dock == DockPlace.Side) DockStrip else 0.dp

            // The list ends where the fold is, so that neither half has the crease in it.
            if (fold != null && fold.isVertical) {
                val left = fold.bounds.left
                val right = width - fold.bounds.right
                if (left - strip >= HalfWidth && right >= HalfWidth) {
                    return WindowLayout(width, height, left, fold.bounds.right - left, dock, fold)
                }
                // Too far to one side. A page across it is better than a list and a page of which
                // one is cut in two.
                if (fold.isBent || fold.bounds.right > left) return WindowLayout(width, height, null, 0.dp, dock, fold)
            }
            val list = if (width - strip >= SplitWidth) (width * 0.42f).coerceIn(360.dp + strip, 420.dp + strip) else null
            return WindowLayout(width, height, list, 0.dp, dock, fold)
        }
    }
}

val LocalWindowLayout = compositionLocalOf { WindowLayout.of(400.dp, 800.dp, null) }

/** Where a list or page is in the window. Trays open over the one they were opened from. */
@Immutable
data class Pane(val start: Dp, val width: Dp, val isList: Boolean)

val LocalPane = compositionLocalOf { Pane(0.dp, 400.dp, false) }

@Composable
fun rememberWindowLayout(activity: Activity): WindowLayout {
    val density = LocalDensity.current
    val size = LocalWindowInfo.current.containerSize
    val feature by produceState<FoldingFeature?>(null, activity) {
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect { info ->
            value = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
        }
    }
    return remember(size, density, feature) {
        with(density) {
            val fold = feature?.let {
                Fold(
                    DpRect(it.bounds.left.toDp(), it.bounds.top.toDp(), it.bounds.right.toDp(), it.bounds.bottom.toDp()),
                    isVertical = it.orientation == FoldingFeature.Orientation.VERTICAL,
                    isBent = it.state == FoldingFeature.State.HALF_OPENED,
                )
            }
            WindowLayout.of(size.width.toDp(), size.height.toDp(), fold)
        }
    }
}

/**
 * Marks the row inside while the page it leads to is open next to the list. Quiet fills in it
 * step up, or a round picture would disappear into the mark.
 */
@Composable
fun OpenMark(isOpen: Boolean, content: @Composable () -> Unit) {
    val mark = Flank.colors.surface
    val outset = if (isOpen) {
        Modifier.drawBehind {
            val outset = 12.dp.toPx()
            drawRoundRect(mark, Offset(-outset, 0f), Size(size.width + outset * 2, size.height), CornerRadius(Radius.medium.toPx()))
        }
    } else {
        Modifier
    }
    CompositionLocalProvider(LocalControlFill provides if (isOpen) Flank.colors.surfaceStrong else LocalControlFill.current) {
        Box(outset, propagateMinConstraints = true) { content() }
    }
}
