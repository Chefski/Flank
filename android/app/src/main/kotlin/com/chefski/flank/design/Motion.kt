package com.chefski.flank.design

import android.content.ContentResolver
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import kotlin.math.PI
import kotlin.math.pow

/**
 * The app's springs. Things move because they went somewhere: pick the curve by what is
 * happening, not by how it looks. `Motion.move<Dp>()` and so on.
 */
object Motion {
    /** A finger going down or up on something. */
    fun <T> press(): SpringSpec<T> = bouncy(0.24f, 0.2f)
    /** Selection moving: tabs, pills, toggles. */
    fun <T> select(): SpringSpec<T> = bouncy(0.34f, 0.2f)
    /** Layout changing size or place: trays, expanding rows, switching sections. */
    fun <T> move(): SpringSpec<T> = bouncy(0.46f, 0.14f)
    /** Rare moments worth a smile: favouriting, a score changing. */
    fun <T> pop(): SpringSpec<T> = bouncy(0.5f, 0.42f)
    /** Content fading in once it has loaded. Fast start, long settle. */
    fun <T> settle(delayMillis: Int = 0): FiniteAnimationSpec<T> = tween(420, delayMillis, SettleEasing)
    /**
     * Something fading out of a place that something else is about to take. Shorter than
     * the rest, so the two are never readable on top of each other.
     */
    fun <T> leave(): FiniteAnimationSpec<T> = tween(120, easing = LinearOutSlowInEasing)
    /** Stand-in for all of the above when animations are turned off. */
    fun <T> reduced(): FiniteAnimationSpec<T> = tween(180, easing = LinearOutSlowInEasing)

    val SettleEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

    /** A spring that takes about [duration] seconds, with 0 for no bounce at all. */
    fun <T> bouncy(duration: Float, bounce: Float): SpringSpec<T> = spring(
        dampingRatio = 1f - bounce,
        stiffness = (2 * PI / duration).pow(2).toFloat(),
    )

    // MARK: Coming and going
    //
    // Nothing is cut off, or drawn over something else, while it moves: what leaves has
    // faded before its neighbours get there, and what arrives waits until there is room.

    /** For rows and lines inside a column that closes up behind them. */
    fun makingWayIn(reduceMotion: Boolean, delayMillis: Int = 100): EnterTransition =
        if (reduceMotion) fadeIn(reduced())
        else fadeIn(settle(delayMillis)) + expandVertically(move(), expandFrom = Alignment.Top, clip = false)

    fun makingWayOut(reduceMotion: Boolean): ExitTransition =
        if (reduceMotion) fadeOut(leave())
        else fadeOut(leave()) + shrinkVertically(move(), shrinkTowards = Alignment.Top, clip = false)
}

/** Whether the system's animations are off, which is Android's way to ask for less motion. */
val LocalReduceMotion = staticCompositionLocalOf { false }

@Composable
internal fun rememberReduceMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    var isOff by remember { mutableStateOf(resolver.areAnimationsOff()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                isOff = resolver.areAnimationsOff()
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer,
        )
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return isOff
}

private fun ContentResolver.areAnimationsOff() =
    Settings.Global.getFloat(this, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
