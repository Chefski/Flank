package com.chefski.flank.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chefski.flank.R

// The visual language: colours, type, corner radii and spacing. Motion is in Motion.kt.
// Screens and components take every one of these from here instead of picking their own.

// MARK: Colour

@Immutable
data class FlankColors(
    val isDark: Boolean,
    /** The page itself: plain white, or true black in dark mode. */
    val canvas: Color,
    /** Quiet fill for controls, tiles and grouped content sitting on the canvas. */
    val surface: Color,
    /** A step up from [surface]: pressed states, selected pills, tracks. */
    val surfaceStrong: Color,
    /** What floats above the page: trays and the dock. */
    val raised: Color,
    /** [surface] for controls inside a tray, which is lighter than [surface] in dark mode. */
    val raisedSurface: Color,
    /** Titles, names and scores. */
    val ink: Color,
    /** Supporting text. Passes 4.5:1 on [canvas] and [surface]. */
    val inkSoft: Color,
    /** Decoration only (dashes, idle icons): too faint for text anyone has to read. */
    val inkFaint: Color,
    /** Text and icons on an [ink] fill. */
    val onInk: Color,
    /** Flank's orange. Used sparingly: favourites, "starting soon". */
    val brand: Color,
    /** [brand] for small text, dark enough to read on the light canvas. */
    val brandText: Color,
    val live: Color,
    val positive: Color,
    val negative: Color,
    val sky: Color,
)

val LightColors = FlankColors(
    isDark = false,
    canvas = Color(0xFFFFFFFF),
    surface = Color(0xFFF5F5F7),
    surfaceStrong = Color(0xFFE9E9ED),
    raised = Color(0xFFFFFFFF),
    raisedSurface = Color(0xFFF5F5F7),
    ink = Color(0xFF111113),
    inkSoft = Color(0xFF6B6B74),
    inkFaint = Color(0xFFC3C3CB),
    onInk = Color(0xFFFFFFFF),
    brand = Color(0xFFFF8A1F),
    brandText = Color(0xFFB85300),
    live = Color(0xFFF5303D),
    positive = Color(0xFF0C8340),
    negative = Color(0xFFD42A36),
    sky = Color(0xFF0A84FF),
)

val DarkColors = FlankColors(
    isDark = true,
    canvas = Color(0xFF000000),
    surface = Color(0xFF19191B),
    surfaceStrong = Color(0xFF2A2A2D),
    raised = Color(0xFF1C1C1E),
    raisedSurface = Color(0xFF2A2A2D),
    ink = Color(0xFFFFFFFF),
    inkSoft = Color(0xFF9C9CA5),
    inkFaint = Color(0xFF4A4A50),
    onInk = Color(0xFF111113),
    brand = Color(0xFFFF9A3D),
    brandText = Color(0xFFFFA552),
    live = Color(0xFFFF4D58),
    positive = Color(0xFF3DD47A),
    negative = Color(0xFFFF6B74),
    sky = Color(0xFF3D9BFF),
)

private val LocalFlankColors = staticCompositionLocalOf { DarkColors }

/** The quiet fill controls sit on. Trays and grouped cards swap it for a step up. */
val LocalControlFill = compositionLocalOf { Color.Unspecified }

// MARK: Type

/** Allo Friendly, the app's typeface, drawn for the size it is used at. */
private fun allo(opticalSize: Float) = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold).map { weight ->
        Font(
            R.font.allo_friendly,
            weight = weight,
            variationSettings = FontVariation.Settings(
                FontVariation.weight(weight.weight),
                FontVariation.Setting("opsz", opticalSize),
            ),
        )
    },
)

private val AlloSmall = allo(12f)
private val AlloText = allo(16f)
private val AlloTitle = allo(23f)
private val AlloDisplay = allo(32f)

private fun style(family: FontFamily, size: Int, lineHeight: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = family,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    fontWeight = weight,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

/** The text styles. Combine with a weight: `Type.body.semibold`. */
object Type {
    val largeTitle = style(AlloDisplay, 34, 41)
    val title = style(AlloDisplay, 28, 34)
    val title2 = style(AlloTitle, 22, 28)
    val title3 = style(AlloTitle, 20, 25)
    val headline = style(AlloText, 17, 22, FontWeight.SemiBold)
    val body = style(AlloText, 17, 22)
    val callout = style(AlloText, 16, 21)
    val subheadline = style(AlloText, 15, 20)
    val footnote = style(AlloSmall, 13, 18)
    val caption = style(AlloSmall, 12, 16)
    val caption2 = style(AlloSmall, 11, 13)

    /** Scores and other big figures, in a size of your own. */
    fun display(size: Float) = largeTitle.copy(fontSize = size.sp, lineHeight = (size * 1.15f).sp)
}

val TextStyle.medium get() = copy(fontWeight = FontWeight.Medium)
val TextStyle.semibold get() = copy(fontWeight = FontWeight.SemiBold)
val TextStyle.bold get() = copy(fontWeight = FontWeight.Bold)
val TextStyle.heavy get() = copy(fontWeight = FontWeight.ExtraBold)

/** Digits of equal width, for numbers that change or line up. */
val TextStyle.tabular get() = copy(fontFeatureSettings = "tnum")

// MARK: Shape and spacing

object Radius {
    /** Small tiles and thumbnails. */
    val small = 14.dp
    /** Grouped surfaces and stat tiles. */
    val medium = 22.dp
    /** The match card and other heroes. */
    val large = 32.dp
    /** Trays. */
    val tray = 38.dp
}

object Space {
    /** Distance from the edge of a pane to its content. */
    val gutter = 20.dp
    /** Between unrelated sections. */
    val section = 32.dp
    /** Vertical padding inside a list row. */
    val row = 12.dp
}

// MARK: Theme

object Flank {
    val colors: FlankColors
        @Composable @ReadOnlyComposable get() = LocalFlankColors.current

    /** The quiet fill for controls here. See [LocalControlFill]. */
    val controlFill: Color
        @Composable @ReadOnlyComposable get() {
            val fill = LocalControlFill.current
            return if (fill == Color.Unspecified) LocalFlankColors.current.surface else fill
        }

    /** Text so large that things side by side have to go under each other. */
    val isLargeText: Boolean
        @Composable @ReadOnlyComposable get() = LocalDensity.current.fontScale >= 1.45f
}

@Composable
fun FlankTheme(isDark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (isDark) DarkColors else LightColors
    // Only for what the system draws for us: text selection, cursors and Glance's fallbacks.
    val material = remember(colors) {
        val base = if (colors.isDark) darkColorScheme() else lightColorScheme()
        base.copy(
            primary = colors.ink,
            onPrimary = colors.onInk,
            background = colors.canvas,
            onBackground = colors.ink,
            surface = colors.canvas,
            onSurface = colors.ink,
            surfaceContainerHigh = colors.raised,
            onSurfaceVariant = colors.inkSoft,
            error = colors.negative,
        )
    }
    MaterialTheme(colorScheme = material) {
        CompositionLocalProvider(
            LocalFlankColors provides colors,
            LocalReduceMotion provides rememberReduceMotion(),
            LocalContentColor provides colors.ink,
            LocalTextStyle provides Type.body,
            content = content,
        )
    }
}

/** Switches the colours for what is inside, such as a light plate behind a dark logo. */
@Composable
fun FlankColorsProvider(colors: FlankColors, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalFlankColors provides colors, LocalContentColor provides colors.ink, content = content)
}
