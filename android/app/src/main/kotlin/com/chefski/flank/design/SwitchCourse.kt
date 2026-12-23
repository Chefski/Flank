package com.chefski.flank.design

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * Moves the rows of a lazy list when a tab swaps them for others: the new ones slide in a
 * short way from the side their tab is on. Give every row below the tabs
 * `Modifier.slidesIn(course)`.
 */
@Stable
class SwitchCourse internal constructor() {
    /** From -1 or 1, for the side they come from, to 0 in place. */
    internal val distance = Animatable(0f)
    internal val visibility = Animatable(1f)
    internal var last by mutableStateOf<Any?>(null)
}

/** @param order The values as the tabs show them, first to last. */
@Composable
fun <T> rememberSwitchCourse(selection: T, order: List<T>): SwitchCourse {
    val course = remember { SwitchCourse().apply { last = selection } }
    val reduceMotion = LocalReduceMotion.current
    LaunchedEffect(selection) {
        val previous = course.last
        if (previous == selection) return@LaunchedEffect
        course.last = selection
        course.visibility.snapTo(0f)
        if (!reduceMotion) {
            @Suppress("UNCHECKED_CAST")
            course.distance.snapTo(if (order.indexOf(selection) >= order.indexOf(previous as T)) 1f else -1f)
        }
    }
    LaunchedEffect(selection) { course.visibility.animateTo(1f, Motion.settle(40)) }
    LaunchedEffect(selection) { course.distance.animateTo(0f, Motion.move()) }
    return course
}

fun Modifier.slidesIn(course: SwitchCourse): Modifier = graphicsLayer {
    alpha = course.visibility.value
    translationX = course.distance.value * 36.dp.toPx()
}
