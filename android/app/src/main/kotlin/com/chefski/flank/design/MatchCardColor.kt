package com.chefski.flank.design

import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Turns a logo's colours into the match card's single flat colour: recognisably the team's,
 * vivid, and always dark enough for white text.
 *
 * Works in OKLCH, where lightness, strength and hue can be changed one at a time without a
 * blue turning purple or a red turning brown.
 */
object MatchCardColor {
    /** For logos without a real colour. Lifted in dark mode, where the canvas is black. */
    fun neutral(isDark: Boolean) = if (isDark) Color(0xFF29292D) else Color(0xFF1C1C1F)

    /** White text on the card has at least this contrast; a little over the 4.5 asked for. */
    const val MinimumContrast = 4.6

    /** Null when the logo is black, white or grey. */
    fun fill(colors: LogoColors?): Color? {
        if (colors == null) return null
        // Most used first, so a small accent only wins when nothing bigger has a colour.
        val source = listOf(colors.background, colors.primary, colors.secondary, colors.detail)
            .firstNotNullOfOrNull { rgb -> Oklch.of(rgb).takeIf { it.chroma > 0.045 } } ?: return null
        var color = Oklch(
            // Navy and maroon would pass as black on a big card.
            lightness = max(source.lightness, 0.42),
            chroma = max(source.chroma, 0.125),
            hue = unmuddied(source.hue),
        )
        while (color.inGamut().contrastWithWhite < MinimumContrast && color.lightness > 0.2) {
            color = color.copy(lightness = color.lightness - 0.005)
        }
        return color.inGamut().toColor()
    }

    /**
     * Yellow dark enough for white text is olive. Gold turns to copper instead, and
     * yellow-green to a clean green.
     */
    private fun unmuddied(hue: Double) = when {
        hue >= 62 && hue < 112 -> 52 + (hue - 62) * 0.2
        hue >= 112 && hue < 142 -> 136 + (hue - 112) * 0.2
        else -> hue
    }

    private data class Oklch(val lightness: Double, val chroma: Double, /** Degrees. */ val hue: Double) {
        /** The colour with just enough strength taken off to exist in sRGB. */
        fun inGamut(): Oklch {
            var color = this
            while (color.chroma > 0 && color.linearRgb.any { it < -0.0005 || it > 1.0005 }) {
                color = color.copy(chroma = max(0.0, color.chroma - 0.004))
            }
            return color
        }

        val contrastWithWhite: Double
            get() {
                val (red, green, blue) = linearRgb
                return 1.05 / (0.2126 * red + 0.7152 * green + 0.0722 * blue + 0.05)
            }

        fun toColor(): Color {
            val (red, green, blue) = linearRgb.map { linear ->
                val value = linear.coerceIn(0.0, 1.0)
                (if (value <= 0.0031308) value * 12.92 else 1.055 * value.pow(1 / 2.4) - 0.055).toFloat()
            }
            return Color(red, green, blue)
        }

        private val linearRgb: List<Double>
            get() {
                val a = chroma * cos(hue * PI / 180)
                val b = chroma * sin(hue * PI / 180)
                val l = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
                val m = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
                val s = (lightness - 0.0894841775 * a - 1.2914855480 * b).pow(3)
                return listOf(
                    4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
                    -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
                    -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
                )
            }

        companion object {
            fun of(rgb: Int): Oklch {
                val r = linear(rgb shr 16 and 0xFF)
                val g = linear(rgb shr 8 and 0xFF)
                val b = linear(rgb and 0xFF)
                val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
                val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
                val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
                val aAxis = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
                val bAxis = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
                val degrees = atan2(bAxis, aAxis) * 180 / PI
                return Oklch(
                    lightness = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
                    chroma = hypot(aAxis, bAxis),
                    hue = if (degrees < 0) degrees + 360 else degrees,
                )
            }

            private fun linear(channel: Int): Double {
                val value = channel / 255.0
                return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
            }
        }
    }
}
