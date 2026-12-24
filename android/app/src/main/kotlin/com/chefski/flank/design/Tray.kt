package com.chefski.flank.design

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.chefski.flank.R
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// The floating card that holds anything one tap away from a page. A Material sheet can't be
// made into this: it sets its own corners and margins and owns the drag.

/**
 * Shows a tray while [isPresented] is true. Content gets the tray's margins and scrolls by
 * itself when it is taller than the screen allows, so don't put it in a scrolling container.
 *
 * It opens over the list or page it belongs to, and stays on one side of a bent fold. Close
 * it from inside with `LocalTray.current?.dismiss()`.
 */
@Composable
fun Tray(isPresented: Boolean, title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    // Outlives `isPresented` by the time the tray takes to leave.
    var isCovering by remember { mutableStateOf(isPresented) }
    LaunchedEffect(isPresented) { if (isPresented) isCovering = true }
    if (!isCovering) return

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        PlainWindow()
        TraySurface(isPresented, title, onDismiss, onClosed = { isCovering = false }, content)
    }
}

/** A tray for [item], shown while it isn't null. Another item updates the open tray in place. */
@Composable
fun <T : Any> ItemTray(
    item: T?,
    title: (T) -> String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.(T) -> Unit,
) {
    // Keeps the tray filled while it leaves, when `item` is already null.
    var last by remember { mutableStateOf(item) }
    SideEffect { if (item != null) last = item }
    val shown = item ?: last ?: return
    Tray(item != null, title(shown), onDismiss) { content(shown) }
}

/** The tray dims and moves by itself; the window around it does nothing. */
@Composable
private fun PlainWindow() {
    val view = LocalView.current
    val isDark = Flank.colors.isDark
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        window.setDimAmount(0f)
        window.setWindowAnimations(-1)
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
        }
    }
}

// MARK: Steps

/** What a tray's content can ask of the tray around it. */
@Stable
class TrayNavigator internal constructor(private val close: () -> Unit) {
    internal var stepTitle by mutableStateOf<String?>(null)
    /** How many steps in the tray is. Zero is where it opened. */
    internal var depth by mutableIntStateOf(0)
    internal var goBack: () -> Unit = {}

    /** Closes the whole tray, from any step. */
    fun dismiss() = close()
}

/** Null outside a tray. */
val LocalTray = compositionLocalOf<TrayNavigator?> { null }

/**
 * Tray content with more than one step. While [step] isn't null its content has slid in over
 * the first one's, the tray has its title, and the X is a back arrow.
 */
@Composable
fun <T : Any> TraySteps(
    step: T?,
    title: (T) -> String,
    onBack: () -> Unit,
    root: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.(T) -> Unit,
) {
    val navigator = LocalTray.current
    val back by rememberUpdatedState(onBack)
    DisposableEffect(navigator, step) {
        navigator?.goBack = { back() }
        navigator?.stepTitle = step?.let(title)
        navigator?.depth = if (step == null) 0 else 1
        onDispose {}
    }
    val travel = if (LocalReduceMotion.current) 0 else with(LocalDensity.current) { 44.dp.roundToPx() }
    AnimatedContent(
        step,
        transitionSpec = {
            val side = if (targetState != null) travel else -travel
            (slideInHorizontally(Motion.move()) { side } + fadeIn(Motion.settle(90))) togetherWith
                (slideOutHorizontally(Motion.move()) { -side } + fadeOut(Motion.leave())) using
                SizeTransform(clip = false) { _, _ -> Motion.move() }
        },
        label = "step",
    ) { shown ->
        Column(Modifier.fillMaxWidth()) { if (shown == null) root() else content(shown) }
    }
}

// MARK: Surface

private val Margin = 10.dp
private val Padding = 20.dp

/** Where the tray is: 0 in place, 1 below the screen, plus what a finger has moved it. */
@Stable
private class TrayPosition(private val scope: CoroutineScope, private val reduceMotion: Boolean) {
    val closed = Animatable(1f)
    val drag = Animatable(0f)
    var height by mutableIntStateOf(0)

    suspend fun open() {
        scope.launch { drag.animateTo(0f, Motion.move()) }
        closed.animateTo(0f, if (reduceMotion) Motion.reduced() else Motion.move())
    }

    /** Quicker than it came: the page underneath can't be used until it is gone. */
    suspend fun close() {
        closed.animateTo(1f, if (reduceMotion) Motion.reduced() else Motion.bouncy(0.32f, 0f))
    }

    fun dragBy(delta: Float) {
        scope.launch {
            // Down is free; up gives less and less.
            val resistance = if (drag.value < 0 || (drag.value == 0f && delta < 0)) 0.25f else 1f
            drag.snapTo(drag.value + delta * resistance)
        }
    }

    /** Returns whether the tray was thrown far enough to close. */
    fun release(velocity: Float): Boolean {
        if (drag.value + velocity * 0.15f > height * 0.45f) return true
        scope.launch { drag.animateTo(0f, Motion.move(), velocity) }
        return false
    }
}

@Composable
private fun TraySurface(
    isPresented: Boolean,
    title: String,
    onDismiss: () -> Unit,
    onClosed: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val reduceMotion = LocalReduceMotion.current
    val colors = Flank.colors
    val position = remember { TrayPosition(scope, reduceMotion) }
    val dismiss by rememberUpdatedState(onDismiss)
    val navigator = remember { TrayNavigator { dismiss() } }

    // Waits for its height, which is how far it has to travel.
    LaunchedEffect(isPresented, position.height > 0) {
        if (position.height == 0) return@LaunchedEffect
        if (isPresented) {
            position.open()
        } else {
            position.close()
            onClosed()
        }
    }

    PredictiveBackHandler(enabled = isPresented) { progress ->
        if (navigator.depth > 0) {
            progress.collect {}
            navigator.goBack()
            return@PredictiveBackHandler
        }
        try {
            progress.collect { position.drag.snapTo(position.height * 0.18f * it.progress) }
            dismiss()
        } catch (cancelled: CancellationException) {
            scope.launch { position.drag.animateTo(0f, Motion.move()) }
            throw cancelled
        }
    }

    val layout = LocalWindowLayout.current
    val pane = LocalPane.current
    val keyboard = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val bars = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomGap = if (keyboard > 0.dp) keyboard + Margin else max(Margin, bars + 4.dp)
    // Standing like a laptop, the tray stays on the half that lies on the table.
    val top = layout.tabletopFold?.bottom ?: (WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + Margin)

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val dragged = (position.drag.value / position.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val strength = (1 - position.closed.value).coerceIn(0f, 1f) * (1 - dragged)
                    drawRect(Color.Black, alpha = (if (colors.isDark) 0.62f else 0.46f) * strength)
                }
                .pointerInput(Unit) { detectTapGestures { dismiss() } }
                .clearAndSetSemantics {},
        )
        Box(
            Modifier.offset(x = pane.start).width(pane.width).align(Alignment.BottomStart),
            contentAlignment = Alignment.BottomCenter,
        ) {
            TrayCard(
                title,
                navigator,
                position,
                onDismiss = { dismiss() },
                Modifier
                    .padding(start = Margin, end = Margin, bottom = bottomGap)
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .heightIn(max = (layout.height - top - bottomGap).coerceAtLeast(160.dp))
                    .offset {
                        val travel = position.height + bottomGap.toPx()
                        IntOffset(0, (position.drag.value + if (reduceMotion) 0f else position.closed.value * travel).roundToInt())
                    }
                    .graphicsLayer {
                        alpha = when {
                            reduceMotion -> 1 - position.closed.value
                            position.height == 0 -> 0f
                            else -> 1f
                        }
                    },
                content,
            )
        }
    }
}

@Composable
private fun TrayCard(
    title: String,
    navigator: TrayNavigator,
    position: TrayPosition,
    onDismiss: () -> Unit,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Flank.colors
    val scroll = rememberScrollState()
    val nested = remember(position) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // On the way back up the tray returns to its place before the content scrolls.
                if (source != NestedScrollSource.UserInput || available.y >= 0 || position.drag.value <= 0) return Offset.Zero
                val used = available.y.coerceAtLeast(-position.drag.value)
                position.dragBy(used)
                return Offset(0f, used)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0) return Offset.Zero
                position.dragBy(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (position.drag.value == 0f) return Velocity.Zero
                if (position.release(available.y)) onDismiss()
                return available
            }
        }
    }
    LaunchedEffect(navigator.depth) { scroll.scrollTo(0) }

    Column(
        modifier
            .onSizeChanged { position.height = it.height }
            .clip(RoundedCornerShape(Radius.tray))
            .background(colors.raised)
            .nestedScroll(nested)
            .draggable(
                rememberDraggableState { position.dragBy(it) },
                Orientation.Vertical,
                onDragStopped = { if (position.release(it)) onDismiss() },
            )
            // Keeps taps in the gaps from reaching the dimmed page.
            .pointerInput(Unit) { detectTapGestures {} }
            .semantics {
                paneTitle = title
                dismiss { onDismiss(); true }
            },
    ) {
        CompositionLocalProvider(LocalControlFill provides colors.raisedSurface, LocalTray provides navigator, LocalReadingMargin provides 0.dp) {
            Row(
                Modifier.fillMaxWidth().padding(start = Padding, end = Padding - 8.dp, top = Padding - 8.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedContent(
                    navigator.stepTitle ?: title,
                    Modifier.weight(1f).defaultMinSize(minHeight = 32.dp),
                    transitionSpec = { fadeIn(Motion.settle(60)) togetherWith fadeOut(Motion.leave()) },
                    contentAlignment = Alignment.CenterStart,
                    label = "title",
                ) {
                    Text(it, Modifier.fillMaxWidth().semantics { heading() }, style = Type.title3.bold, color = colors.ink)
                }
                val isInside = navigator.depth > 0
                Box(
                    Modifier
                        .size(48.dp)
                        .pressable { if (isInside) navigator.goBack() else onDismiss() }
                        .semantics { contentDescription = if (isInside) "Back" else "Close" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(32.dp).background(colors.raisedSurface, CircleShape), contentAlignment = Alignment.Center) {
                        FlankIcon(if (isInside) R.drawable.ic_back else R.drawable.ic_close, size = 18.dp, color = colors.inkSoft)
                    }
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    // Long content melts away under the title instead of being cut off by it.
                    .drawWithContent {
                        drawContent()
                        if (scroll.value > 0) {
                            val fade = 16.dp.toPx()
                            drawRect(
                                Brush.verticalGradient(listOf(colors.raised, colors.raised.copy(alpha = 0f)), 0f, fade),
                                size = Size(size.width, fade),
                            )
                        }
                    }
                    .verticalScroll(scroll)
                    .padding(start = Padding, end = Padding, bottom = Padding),
                content = content,
            )
        }
    }
}
