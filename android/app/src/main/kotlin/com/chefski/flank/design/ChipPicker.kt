package com.chefski.flank.design

import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The app's one style for picking between chips: a scrolling row of capsules with one
 * selected. See DESIGN.md.
 *
 * A single solid pill marks the selection. On a change it lifts off the row, travels to the
 * new chip above the others, and settles, with labels inverting exactly at its edge. The row
 * scrolls to keep the selected chip in the middle.
 *
 * Give it the full width of the pane: it insets its own ends and scrolls edge to edge.
 *
 * @param title What is being picked, for TalkBack.
 * @param margin The scrolling content's side margins. Pass 0 inside a container that
 *   already has them.
 * @param label Drawn twice, once per colour, so it must depend only on the option. Leave its
 *   main text's colour unset so that it inverts under the pill.
 */
@Composable
fun <T> ChipPicker(
    title: String,
    options: List<T>,
    selection: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    margin: Dp = Space.gutter,
    isEnabled: (T) -> Boolean = { true },
    label: @Composable (T) -> Unit,
) {
    val colors = Flank.colors
    val reduceMotion = LocalReduceMotion.current
    val haptics = LocalHapticFeedback.current
    val scroll = rememberScrollState()
    var width by remember { mutableIntStateOf(0) }
    /** Where each chip is in the row, its room above and below included. */
    val places = remember { mutableStateMapOf<T, Rect>() }
    val ends = remember { Animatable(PillEnds(0f, 0f), PillEnds.Converter) }
    val lift = remember { Animatable(0f) }
    var shown by remember { mutableStateOf<T?>(null) }
    val target = places[selection]

    LaunchedEffect(selection, target) {
        val place = target?.let { PillEnds(it.left, it.right) } ?: return@LaunchedEffect
        val travels = shown != null && shown != selection && !reduceMotion
        shown = selection
        if (travels) {
            launch {
                lift.animateTo(1f, Motion.bouncy(0.2f, 0f))
                lift.animateTo(0f, Motion.bouncy(0.38f, 0.2f))
            }
            // Starts a beat late, so the pill is off the row before it travels.
            delay(50)
            ends.animateTo(place, Motion.bouncy(0.42f, 0.1f))
        } else {
            ends.snapTo(place)
        }
    }

    var hasCentred by remember { mutableStateOf(false) }
    LaunchedEffect(selection, target, width) {
        if (target == null || width == 0) return@LaunchedEffect
        val centre = (target.center.x - width / 2f).toInt().coerceIn(0, scroll.maxValue)
        if (hasCentred && !reduceMotion) scroll.animateScrollTo(centre, Motion.move()) else scroll.scrollTo(centre)
        hasCentred = true
    }

    Box(
        modifier
            .fillMaxWidth()
            .onSizeChanged { width = it.width }
            .horizontalScroll(scroll)
            .semantics { contentDescription = title }
            .selectableGroup(),
    ) {
        Box(Modifier.padding(horizontal = margin)) {
            ChipRow(options) { option ->
                val isSelected = option == selection
                Box(
                    Modifier
                        .onPlaced { if (places[option] != it.boundsInParent()) places[option] = it.boundsInParent() }
                        .pressableChoice(isSelected, Press.Pill, enabled = isEnabled(option)) {
                            if (!isSelected) {
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                onSelect(option)
                            }
                        }
                        .padding(vertical = ChipInset)
                        .background(Flank.controlFill, CircleShape),
                ) {
                    ChipFace { label(option) }
                }
            }
            // The same labels in the opposite colours, showing only through the pill. They lie
            // exactly over the ones in the row, or letters would be cut in two at its edge.
            val outline = remember { Path() }
            val lifted = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
            Box(
                Modifier
                    .matchParentSize()
                    .clearAndSetSemantics {}
                    .drawWithContent {
                        if (shown == null) return@drawWithContent
                        val inset = ChipInset.toPx()
                        val height = lift.value.coerceAtLeast(0f)
                        val growth = (size.height - inset * 2) * 0.13f * height / 2
                        val rect = Rect(
                            ends.value.left - growth, inset - growth,
                            ends.value.right + growth, size.height - inset + growth,
                        )
                        val radius = CornerRadius(rect.height / 2)
                        if (height > 0.01f) {
                            lifted.color = colors.ink.toArgb()
                            lifted.setShadowLayer(
                                11.dp.toPx() * height, 0f, 5.dp.toPx() * height,
                                android.graphics.Color.argb((87 * height.coerceAtMost(1f)).toInt(), 0, 0, 0),
                            )
                            drawIntoCanvas {
                                it.nativeCanvas.drawRoundRect(
                                    rect.left, rect.top, rect.right, rect.bottom, radius.x, radius.y, lifted,
                                )
                            }
                        }
                        drawRoundRect(colors.ink, rect.topLeft, rect.size, radius)
                        outline.reset()
                        outline.addRoundRect(RoundRect(rect, radius))
                        clipPath(outline) { this@drawWithContent.drawContent() }
                    },
            ) {
                FlankColorsProvider(if (colors.isDark) LightColors else DarkColors) {
                    ChipRow(options) { option ->
                        Box(Modifier.padding(vertical = ChipInset)) { ChipFace { label(option) } }
                    }
                }
            }
        }
    }
}

/** The room above and below a 36dp chip that makes it a full 48dp target. */
private val ChipInset = 6.dp

@Composable
private fun <T> ChipRow(options: List<T>, chip: @Composable (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        for (option in options) chip(option)
    }
}

@Composable
private fun ChipFace(label: @Composable () -> Unit) {
    Box(
        Modifier.defaultMinSize(minHeight = 36.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(
            LocalTextStyle provides Type.subheadline.semibold,
            LocalContentColor provides Flank.colors.ink,
            content = label,
        )
    }
}

private data class PillEnds(val left: Float, val right: Float) {
    companion object {
        val Converter = TwoWayConverter<PillEnds, AnimationVector2D>(
            { AnimationVector2D(it.left, it.right) },
            { PillEnds(it.v1, it.v2) },
        )
    }
}
