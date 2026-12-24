package com.chefski.flank.match

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.design.Flank
import com.chefski.flank.design.LocalReduceMotion
import com.chefski.flank.design.Motion
import com.chefski.flank.design.Radius
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.launch

/** How far each card behind shows above the one in front of it. */
private val Peek = 11.dp
private const val VisibleBehind = 2

/**
 * Live matches as a stack of cards. Swiping the front card either way tucks it in at the back
 * and the next one steps forward. A single match is just its card.
 */
@Composable
fun MatchCardDeck(matches: List<V3Match>, modifier: Modifier = Modifier) {
    if (matches.size < 2) {
        matches.firstOrNull()?.let { MatchCardLink(it, modifier.fillMaxWidth()) }
        return
    }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val reduceMotion = LocalReduceMotion.current
    // By id, not index: refreshes can add and remove matches at any time.
    var frontId by rememberSaveable { mutableStateOf<Int?>(null) }
    val front = matches.indexOfFirst { it.id == frontId }.coerceAtLeast(0)
    var width by remember { mutableIntStateOf(0) }
    val drag = remember { Animatable(0f) }
    /** The card that was just swiped away, sliding in behind the others. */
    var tuckingId by remember { mutableStateOf<Int?>(null) }
    /** 1 when that card is out at the side and as large as the front one, 0 once at the back. */
    val tuck = remember { Animatable(0f) }
    var tuckSide by remember { mutableFloatStateOf(1f) }
    val behind = (matches.size - 1).coerceAtMost(VisibleBehind)

    fun next() {
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        frontId = matches[(front + 1) % matches.size].id
    }

    fun release(velocity: Float) {
        // Where the card would coast to; a short flick counts as much as a long drag.
        val landing = drag.value + velocity * 0.18f
        val leaves = width > 0 && abs(landing) > width * 0.35f && landing.sign == drag.value.sign
        scope.launch {
            if (!leaves) {
                drag.animateTo(0f, Motion.move(), velocity)
            } else if (reduceMotion) {
                next()
                drag.snapTo(0f)
            } else {
                val side = drag.value.sign
                // Turns around as soon as it is clear of the stack, so that changing places in
                // it can't be seen.
                val out = side * (width + 40.dp.value)
                drag.animateTo(out, Motion.bouncy(0.2f, 0f), velocity) {
                    if (abs(value) >= width * 0.92f) launch { stop() }
                }
                tuckingId = matches[front].id
                tuckSide = side
                tuck.snapTo(1f)
                next()
                drag.snapTo(0f)
                tuck.animateTo(0f, Motion.move())
                tuckingId = null
            }
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SameHeight(
            Modifier
                .fillMaxWidth()
                .padding(top = Peek * behind)
                .onSizeChanged { width = it.width }
                .draggable(
                    rememberDraggableState { delta -> scope.launch { drag.snapTo(drag.value + delta) } },
                    Orientation.Horizontal,
                    enabled = tuckingId == null,
                    onDragStopped = { release(it) },
                ),
        ) {
            matches.forEachIndexed { index, match ->
                key(match.id) {
                    val place = (index - front + matches.size) % matches.size
                    val isFront = place == 0
                    val isTucking = match.id == tuckingId && !isFront
                    // Cards further back than the visible ones are only there to come forward.
                    val isShown = isFront || isTucking || place <= behind + 1
                    // How many cards deep it looks. Between whole numbers while the front one moves.
                    fun depth(): Float = when {
                        isFront -> 0f
                        isTucking -> behind * (1 - tuck.value)
                        else -> {
                            val progress = if (width > 0 && !reduceMotion) (abs(drag.value) / (width * 0.8f)).coerceAtMost(1f) else 0f
                            (place - progress).coerceIn(0f, behind.toFloat())
                        }
                    }
                    Box(
                        Modifier
                            .zIndex(if (isTucking) -matches.size.toFloat() else -place.toFloat())
                            .graphicsLayer {
                                val depth = depth()
                                val x = if (isFront) drag.value else if (isTucking) tuckSide * tuck.value * size.width else 0f
                                transformOrigin = TransformOrigin(0.5f, 0f)
                                scaleX = 1 - 0.07f * depth
                                scaleY = scaleX
                                translationX = x
                                translationY = -Peek.toPx() * depth
                                rotationZ = if (reduceMotion || size.width == 0f) 0f else x / size.width * 4
                                alpha = if (isShown) 1f else 0f
                            }
                            // Tells neighbours of the same colour apart, with no shadow.
                            .drawWithContent {
                                drawContent()
                                val shade = 0.14f * depth()
                                if (shade > 0f) drawRoundRect(Color.Black, cornerRadius = CornerRadius(Radius.large.toPx()), alpha = shade)
                            }
                            .semantics {
                                if (isFront) {
                                    stateDescription = "${index + 1} of ${matches.size}"
                                    customActions = listOf(CustomAccessibilityAction("Next match") { next(); true })
                                } else {
                                    hideFromAccessibility()
                                }
                            },
                        propagateMinConstraints = true,
                    ) { MatchCardLink(match) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (match in matches) {
                val isCurrent = match.id == matches[front].id
                val length by animateDpAsState(if (isCurrent) 18.dp else 6.dp, Motion.select(), label = "dot")
                Box(
                    Modifier.width(length).height(6.dp)
                        .background(if (isCurrent) Flank.colors.ink else Flank.colors.inkFaint, CircleShape),
                )
            }
        }
    }
}

/** Every card on top of the others and as tall as the tallest, so none sticks out below. */
@Composable
private fun SameHeight(modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val height = measurables.maxOfOrNull { it.minIntrinsicHeight(constraints.maxWidth) } ?: 0
        val cards = measurables.map { it.measure(constraints.copy(minWidth = constraints.maxWidth, minHeight = height, maxHeight = height)) }
        layout(constraints.maxWidth, height) { cards.forEach { it.place(0, 0) } }
    }
}
