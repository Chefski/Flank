package com.chefski.flank.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import com.chefski.flank.R
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

// The two kinds of screen: `ScreenScaffold` for the root of a tab and `DetailScreen` for
// anything opened from it.

/** Emits when the current tab is tapped again. The scaffold scrolls to the top by itself. */
val LocalScrollToTop = compositionLocalOf<SharedFlow<Unit>> { MutableSharedFlow() }

/** What the back button of a [DetailScreen] does. Null where there is nothing to go back to. */
val LocalBack = compositionLocalOf<(() -> Unit)?> { null }

// MARK: Tab roots

/**
 * The root screen of a tab: a big title that shrinks into a thin bar as you scroll, round
 * buttons that stay put, and room at the end for the dock.
 *
 * - [content] is one lazy list that spans the whole pane: rows take `Modifier.gutter()`
 *   themselves, so that sideways scrollers can reach the edges.
 * - [pinnedHeader] inside it scrolls with the content until it meets the bar, then sticks.
 * - [trailing] holds at most two [CircleIconButton]s.
 *
 * @param onRefresh Pulling down runs this; the spinner shows until it returns.
 * @param resetKey When this changes the list goes back to its top, or to where the pinned
 *   header sticks. Pass the selection of tabs in the header, so a new list doesn't open
 *   halfway down.
 */
@Composable
fun ScreenScaffold(
    title: String,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    resetKey: Any? = null,
    onRefresh: (suspend () -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val scroll = remember(state) { ListScroll(state) }
    val scrollToTop = LocalScrollToTop.current
    val reduceMotion = LocalReduceMotion.current
    LaunchedEffect(scrollToTop) {
        scrollToTop.collect { if (reduceMotion) state.scrollToItem(0) else state.animateScrollToItem(0) }
    }
    val density = LocalDensity.current
    val barHeight = max(BarHeight, with(density) { Type.largeTitle.lineHeight.toDp() } + 8.dp)
    val hasDock = LocalWindowLayout.current.dock == DockPlace.Bottom

    ScreenFrame(
        modifier = modifier.semantics { paneTitle = title },
        state = state,
        scroll = scroll,
        resetKey = resetKey,
        onRefresh = onRefresh,
        bottomRoom = if (hasDock) DockMetrics.Clearance else 24.dp,
        bottomFade = hasDock,
        bar = {
            Box(Modifier.fillMaxWidth().height(barHeight).gutter()) {
                Text(
                    title,
                    Modifier
                        .align(Alignment.CenterStart)
                        .graphicsLayer {
                            translationY = -scroll.offset
                            alpha = 1f - (scroll.offset / (size.height - 16.dp.toPx()).coerceAtLeast(1f) * 1.5f).coerceIn(0f, 1f)
                        }
                        .semantics { heading() },
                    style = Type.largeTitle.bold,
                    color = Flank.colors.ink,
                    maxLines = 1,
                )
                BarTitle(title, isShown = scroll.isPast(barHeight - 14.dp), Modifier.align(Alignment.Center))
                Row(Modifier.align(Alignment.CenterEnd), content = trailing)
            }
        },
        content = content,
    )
}

// MARK: Opened pages

/**
 * A page opened from a list or another page: a bar with our own round back button and the
 * page's buttons, and no dock.
 *
 * [title] shows small in the bar only once the page's own heading, its first [headingItems]
 * items, has scrolled away. Pass null for a bar that never has a title. [picture] comes and
 * goes with it: a small copy of the page's own, of about 28dp.
 *
 * @param resetKey When this changes, the page goes back to where the pinned header sticks. Pass
 *   the section chosen in it, and give what is below `Modifier.holdsPage()`.
 */
@Composable
fun DetailScreen(
    title: String?,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    headingItems: Int = 1,
    resetKey: Any? = null,
    onRefresh: (suspend () -> Unit)? = null,
    picture: (@Composable () -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val scroll = remember(state) { ListScroll(state) }
    val isHeadingGone by remember(state, headingItems) {
        derivedStateOf { state.firstVisibleItemIndex >= headingItems }
    }
    ScreenFrame(
        modifier = modifier.semantics { if (title != null) paneTitle = title },
        state = state,
        scroll = scroll,
        resetKey = resetKey,
        onRefresh = onRefresh,
        bottomRoom = 32.dp,
        bottomFade = false,
        bar = { DetailBar(title, isTitleShown = isHeadingGone, picture, trailing) },
        content = content,
    )
}

/** The bar of a [DetailScreen], for the pages that bring a layout of their own. */
@Composable
fun DetailBar(
    title: String?,
    isTitleShown: Boolean,
    picture: (@Composable () -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val back = LocalBack.current
    // The buttons' own room lines their circles up with the gutter.
    Row(
        Modifier.fillMaxWidth().heightIn(min = BarHeight).padding(horizontal = pageGutter - 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (back != null) CircleIconButton(R.drawable.ic_back, "Back", onClick = back)
        Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            if (title != null) BarTitle(title, isTitleShown, picture = picture)
        }
        trailing()
    }
}

@Composable
private fun BarTitle(
    title: String,
    isShown: Boolean,
    modifier: Modifier = Modifier,
    picture: (@Composable () -> Unit)? = null,
) {
    AnimatedVisibility(
        isShown,
        modifier,
        enter = fadeIn(Motion.settle()) + slideInVertically(Motion.move()) { it / 2 },
        exit = fadeOut(Motion.leave()) + slideOutVertically(Motion.move()) { it / 2 },
    ) {
        // The bar is thin at every text size; the big title does the growing.
        val density = LocalDensity.current
        val capped = remember(density) {
            androidx.compose.ui.unit.Density(density.density, density.fontScale.coerceAtMost(1.3f))
        }
        CompositionLocalProvider(LocalDensity provides capped) {
            Row(
                // The heading in the page says the same.
                Modifier.clearAndSetSemantics {},
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                picture?.invoke()
                Text(title, style = Type.headline, color = Flank.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// MARK: The frame both share

@Composable
private fun ScreenFrame(
    modifier: Modifier,
    state: LazyListState,
    scroll: ListScroll,
    resetKey: Any?,
    onRefresh: (suspend () -> Unit)?,
    bottomRoom: androidx.compose.ui.unit.Dp,
    bottomFade: Boolean,
    bar: @Composable () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val canvas = Flank.colors.canvas
    val margin = rememberReadingMargin()
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val log = remember { EntranceLog() }
    val hold = rememberPageHold(resetKey, state)
    Column(
        modifier
            .fillMaxSize()
            .background(canvas)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .semantics { isTraversalGroup = true },
    ) {
        CompositionLocalProvider(LocalReadingMargin provides margin, content = bar)
        RefreshBox(onRefresh, Modifier.weight(1f)) {
            CompositionLocalProvider(
                LocalReadingMargin provides margin,
                LocalEntranceLog provides log,
                LocalListScroll provides scroll,
                LocalPageHold provides hold,
            ) {
                LazyColumn(
                    state = state,
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { hold.height = it.height }
                        .drawWithContent {
                            drawContent()
                            // Rows dissolve into the bar instead of being cut off by it.
                            drawTopFade(canvas, scroll.edge(16.dp.toPx()) * if (scroll.isHeaderStuck) 0f else 1f)
                            if (bottomFade) drawBottomFade(canvas, bottomRoom.toPx() + bottomInset.toPx())
                        },
                    contentPadding = PaddingValues(bottom = bottomRoom + bottomInset),
                    content = content,
                )
            }
        }
    }
}

/** What a list and its rows need when a page is wider than text should be. */
@Composable
private fun rememberReadingMargin() = ((LocalPane.current.width - ReadingWidth) / 2).coerceAtLeast(0.dp)

/** Runs [onRefresh] when what scrolls inside is pulled down, and shows a spinner until it returns. */
@Composable
internal fun RefreshBox(onRefresh: (suspend () -> Unit)?, modifier: Modifier, content: @Composable () -> Unit) {
    if (onRefresh == null) {
        Box(modifier) { content() }
        return
    }
    val scope = rememberCoroutineScope()
    var isRefreshing by remember { mutableStateOf(false) }
    val pull = rememberPullToRefreshState()
    Box(
        modifier.pullToRefresh(isRefreshing, pull) {
            scope.launch {
                isRefreshing = true
                try {
                    onRefresh()
                } finally {
                    isRefreshing = false
                }
            }
        },
    ) {
        content()
        PullToRefreshDefaults.Indicator(
            state = pull,
            isRefreshing = isRefreshing,
            modifier = Modifier.align(Alignment.TopCenter),
            containerColor = Flank.colors.raised,
            color = Flank.colors.ink,
        )
    }
}

/** Whether a short section is stretched to fill the page, and how high that is. */
@Stable
private class PageHold {
    var isOn by mutableStateOf(false)
    var height by mutableIntStateOf(0)
}

private val LocalPageHold = compositionLocalOf<PageHold?> { null }

/**
 * For the content below a pinned header: keeps it as high as the page after a switch from a
 * long section to a short one, so that the header can stay where it is.
 */
@Composable
fun Modifier.holdsPage(): Modifier {
    val hold = LocalPageHold.current ?: return this
    return layout { measurable, constraints ->
        val least = if (hold.isOn) hold.height.coerceAtMost(constraints.maxHeight) else 0
        val placeable = measurable.measure(constraints.copy(minHeight = least.coerceAtLeast(constraints.minHeight)))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

@Composable
private fun rememberPageHold(key: Any?, state: LazyListState): PageHold {
    val hold = remember { PageHold() }
    // Not in an effect: the new section is measured before one would run, and the list would
    // already have scrolled up to fit it.
    val last = remember { arrayOf(key) }
    if (last[0] != key) {
        last[0] = key
        hold.isOn = Snapshot.withoutReadObservation { state.canScrollBackward }
    }
    LaunchedEffect(key) {
        val header = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == PinnedKey }
        // Only once the header has stuck: before that there is still something above it to see.
        if (header != null && header.offset <= 0 && hold.isOn) state.scrollToItem(header.index)
    }
    // Back at the top, giving up the room moves nothing.
    LaunchedEffect(state) { snapshotFlow { state.canScrollBackward }.collect { if (!it) hold.isOn = false } }
    return hold
}

// MARK: Pinned headers

private const val PinnedKey = "pinned"

private val LocalListScroll = compositionLocalOf<ListScroll?> { null }

/**
 * A header, such as tabs or a [ChipPicker], that sticks below the bar once it gets there. One
 * per screen. It spans the whole pane and brings its own gutter.
 */
fun LazyListScope.pinnedHeader(content: @Composable () -> Unit) {
    stickyHeader(key = PinnedKey, contentType = PinnedKey) {
        val canvas = Flank.colors.canvas
        val scroll = LocalListScroll.current
        Box(
            Modifier
                .fillMaxWidth()
                .drawWithContent {
                    drawRect(canvas)
                    drawContent()
                    if (scroll?.isHeaderStuck == true) {
                        val fade = FadeLength.toPx()
                        drawRect(
                            Brush.verticalGradient(listOf(canvas, canvas.copy(alpha = 0f)), size.height, size.height + fade),
                            Offset(0f, size.height), Size(size.width, fade),
                        )
                    }
                },
        ) { content() }
    }
}

// MARK: Scrolling

/**
 * How far a lazy list has moved. Read it while drawing, not composing: it changes with every
 * frame of a scroll.
 */
@Stable
private class ListScroll(private val state: LazyListState) {
    /** Heights of the first items. A lazy list only knows those of the ones on screen. */
    private val heights = HashMap<Int, Int>()

    /** From the top, or a very long way once that is far out of sight. */
    val offset: Float by derivedStateOf {
        for (item in state.layoutInfo.visibleItemsInfo) {
            if (item.index > KnownItems) break
            heights[item.index] = item.size
        }
        val first = state.firstVisibleItemIndex
        if (first > KnownItems) FarAway
        else (0 until first).fold(state.firstVisibleItemScrollOffset.toFloat()) { sum, index -> sum + (heights[index] ?: FarAway.toInt()) }
    }

    val isHeaderStuck: Boolean by derivedStateOf {
        val header = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == PinnedKey }
        header != null && header.offset <= 0 && offset > 1f && state.firstVisibleItemIndex >= header.index
    }

    /** Fades an edge in over [length] once there is content under it. */
    fun edge(length: Float) = (offset / length).coerceIn(0f, 1f)

    private companion object {
        const val KnownItems = 6
        const val FarAway = 10_000f
    }
}

@Composable
private fun ListScroll.isPast(distance: androidx.compose.ui.unit.Dp): Boolean {
    val pixels = with(LocalDensity.current) { distance.toPx() }
    val isPast by remember(this, pixels) { derivedStateOf { offset > pixels } }
    return isPast
}

private fun ContentDrawScope.drawTopFade(canvas: Color, strength: Float) {
    if (strength <= 0f) return
    val fade = FadeLength.toPx()
    drawRect(
        Brush.verticalGradient(listOf(canvas, canvas.copy(alpha = 0f)), 0f, fade), size = Size(size.width, fade), alpha = strength,
    )
}

/** Rows dissolve into the canvas behind the dock instead of colliding with it. */
private fun ContentDrawScope.drawBottomFade(canvas: Color, room: Float) {
    val top = size.height - room
    drawRect(
        Brush.verticalGradient(
            0f to canvas.copy(alpha = 0f), 0.6f to canvas.copy(alpha = 0.85f), 1f to canvas, startY = top, endY = size.height,
        ),
        Offset(0f, top), Size(size.width, room),
    )
}

/** The bars of both kinds of screen, so nothing hops when a page opens. */
private val BarHeight = 56.dp
private val FadeLength = 20.dp
/** Lists and pages in wide windows don't get wider than this. */
private val ReadingWidth = 720.dp
