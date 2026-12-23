package com.chefski.flank.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** A score that rolls to its new value, with a small pop so a glance catches the change. */
@Composable
fun ScoreDigits(value: Int?, style: TextStyle, modifier: Modifier = Modifier, color: Color = Flank.colors.ink) {
    val reduceMotion = LocalReduceMotion.current
    val pop = remember { Animatable(1f) }
    var last by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value == last) return@LaunchedEffect
        last = value
        if (reduceMotion) return@LaunchedEffect
        pop.animateTo(1.16f, Motion.press())
        pop.animateTo(1f, Motion.pop())
    }
    AnimatedContent(
        targetState = value,
        modifier = modifier.graphicsLayer {
            scaleX = pop.value
            scaleY = pop.value
        },
        transitionSpec = {
            val rises = (targetState ?: 0) >= (initialState ?: 0)
            val direction = if (reduceMotion) 0 else if (rises) 1 else -1
            (slideInVertically(Motion.move()) { it / 2 * direction } + fadeIn(Motion.settle())) togetherWith
                (slideOutVertically(Motion.move()) { -it / 2 * direction } + fadeOut(Motion.leave())) using
                SizeTransform(clip = false)
        },
        label = "score",
    ) {
        Text(it?.toString() ?: "–", style = style.tabular, color = color, maxLines = 1, softWrap = false)
    }
}

/**
 * Both scores around a dash, "2–1", with the losing side stepped back.
 *
 * @param loser 0 or 1 for the side to soften; null while nobody has lost.
 */
@Composable
fun ScorePair(
    first: Int?,
    second: Int?,
    style: TextStyle,
    modifier: Modifier = Modifier,
    loser: Int? = null,
    color: Color = Flank.colors.ink,
    softColor: Color = Flank.colors.inkSoft,
    spacing: Dp = 1.dp,
) {
    // First team first, also where the interface runs right to left.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(modifier, Arrangement.spacedBy(spacing), Alignment.CenterVertically) {
            ScoreDigits(first, style, color = if (loser == 0) softColor else color)
            // Narrowed: at large sizes a full dash is as loud as the digits.
            Text("–", Modifier.graphicsLayer { scaleX = 0.74f }, style = style, color = softColor)
            ScoreDigits(second, style, color = if (loser == 1) softColor else color)
        }
    }
}

/** "Happening now": a dot with a ring that keeps spreading from it. Still without animations. */
@Composable
fun LiveDot(modifier: Modifier = Modifier, size: Dp = 8.dp, color: Color = Flank.colors.live) {
    val scaled = size * LocalDensity.current.fontScale.coerceAtLeast(1f)
    if (LocalReduceMotion.current) {
        Spacer(modifier.size(scaled).drawBehind { drawCircle(color) })
        return
    }
    val ripple = rememberInfiniteTransition(label = "live").animateFloat(
        0f, RippleTotal, infiniteRepeatable(tween(RippleTotal.toInt(), easing = LinearEasing), RepeatMode.Restart), label = "ripple",
    )
    Spacer(
        modifier.size(scaled).drawBehind {
            // Read here, so that a ripple only draws this dot again.
            val progress = Motion.SettleEasing.transform((ripple.value / RippleLength).coerceAtMost(1f))
            if (progress < 1f) drawCircle(color, this.size.minDimension / 2 * (1 + 1.5f * progress), alpha = 0.5f * (1 - progress))
            drawCircle(color)
        },
    )
}

/** One ripple, and the rest after it before the next. In milliseconds. */
private const val RippleLength = 1100f
private const val RippleTotal = 1600f
