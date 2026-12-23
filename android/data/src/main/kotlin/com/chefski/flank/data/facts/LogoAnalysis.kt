package com.chefski.flank.data.facts

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The dominant colours of a logo, as opaque ARGB: the one it uses most, then up to three that
 * stand out against it.
 */
data class LogoColors(
    val background: Int,
    val primary: Int,
    val secondary: Int,
    val detail: Int,
)

/** How a logo's visible pixels read against a plain surface. */
enum class LogoTone {
    /** Black or dark grey with no real colour, like the EMEA "X": inverted on dark surfaces. */
    DarkMonochrome,

    /** Mostly dark but with some colour: set on a light plate on dark surfaces. */
    DarkColored,

    /** White or light grey with no real colour: inverted on light surfaces. */
    LightMonochrome,

    /** Reads fine on either surface. */
    Balanced,
}

/** Everything the app reads from a logo's pixels. */
data class LogoAnalysis(
    /** Null when the image has no visible pixels. */
    val colors: LogoColors?,
    val tone: LogoTone,
) {
    companion object {
        /**
         * VLR.GG serves most logos at 200 px, so they are read at their own size and only larger
         * ones need scaling down first.
         */
        const val MAX_PIXEL_SIZE = 200

        /** Tone is judged on a much smaller copy, which averages out fine detail. */
        private const val TONE_SIDE = 32

        /**
         * Slow enough to keep off the main thread.
         *
         * @param pixels ARGB, row by row, as `Bitmap.getPixels` gives them.
         */
        fun of(pixels: IntArray, width: Int, height: Int): LogoAnalysis? {
            if (width <= 0 || height <= 0 || pixels.size < width * height) return null
            return LogoAnalysis(LogoPalette.colors(pixels), tone(pixels, width, height))
        }

        private fun tone(pixels: IntArray, width: Int, height: Int): LogoTone {
            var opaque = 0
            var dark = 0
            var light = 0
            var saturation = 0.0
            for (row in 0 until TONE_SIDE) {
                for (column in 0 until TONE_SIDE) {
                    val pixel = average(pixels, width, height, column, row)
                    if (pixel[3] <= 0.5) continue
                    // Without its transparency, so anti-aliased edges don't read as dark.
                    val (red, green, blue) = List(3) { pixel[it] / pixel[3] }
                    val highest = maxOf(red, green, blue)
                    val luminance = 0.2126 * red + 0.7152 * green + 0.0722 * blue
                    opaque += 1
                    if (highest > 0) saturation += (highest - minOf(red, green, blue)) / highest
                    if (luminance < 0.28) dark += 1
                    if (luminance > 0.85) light += 1
                }
            }
            // A logo on an opaque square (most JPEGs) already carries its own contrast.
            if (opaque == 0 || opaque >= TONE_SIDE * TONE_SIDE * 0.92) return LogoTone.Balanced
            val meanSaturation = saturation / opaque
            return when {
                dark > opaque * 0.6 -> if (meanSaturation < 0.12) LogoTone.DarkMonochrome else LogoTone.DarkColored
                light > opaque * 0.75 && meanSaturation < 0.1 -> LogoTone.LightMonochrome
                else -> LogoTone.Balanced
            }
        }

        /** The mean of the pixels under one cell of the small copy: premultiplied RGB, then alpha. */
        private fun average(pixels: IntArray, width: Int, height: Int, column: Int, row: Int): DoubleArray {
            val left = column * width / TONE_SIDE
            val right = max((column + 1) * width / TONE_SIDE, left + 1)
            val top = row * height / TONE_SIDE
            val bottom = max((row + 1) * height / TONE_SIDE, top + 1)
            val sum = DoubleArray(4)
            for (y in top until bottom) {
                for (x in left until right) {
                    val pixel = pixels[y * width + x]
                    val alpha = (pixel ushr 24) / 255.0
                    sum[0] += (pixel shr 16 and 0xFF) / 255.0 * alpha
                    sum[1] += (pixel shr 8 and 0xFF) / 255.0 * alpha
                    sum[2] += (pixel and 0xFF) / 255.0 * alpha
                    sum[3] += alpha
                }
            }
            val count = (right - left) * (bottom - top)
            return DoubleArray(4) { sum[it] / count }
        }
    }
}

/** Picks a logo's dominant colours. */
private object LogoPalette {
    fun colors(pixels: IntArray): LogoColors? {
        val counts = HashMap<Rgb, Int>()
        for (pixel in pixels) {
            val alpha = pixel ushr 24
            if (alpha < 127) continue
            fun channel(shift: Int) = ((pixel shr shift and 0xFF) * alpha + 127) / 255
            counts.merge(Rgb(channel(16), channel(8), channel(0)), 1, Int::plus)
        }
        val background = background(counts) ?: return null
        val filler = if (background.isDark) Rgb(255, 255, 255) else Rgb(0, 0, 0)
        val accents = accents(counts, background) + List(3) { filler }
        return LogoColors(background.argb, accents[0].argb, accents[1].argb, accents[2].argb)
    }

    /**
     * The most common colour, passing over black and white for a real colour that covers at
     * least 30% as many pixels.
     */
    private fun background(counts: Map<Rgb, Int>): Rgb? {
        // The colour itself breaks ties, so a logo gets the same colours on every launch.
        val ranked = counts.entries.sortedWith(
            compareByDescending<Map.Entry<Rgb, Int>> { it.value }.thenByDescending { it.key.argb },
        )
        val top = ranked.firstOrNull() ?: return null
        if (!top.key.isBlackOrWhite) return top.key
        return ranked.takeWhile { it.value > top.value * 0.3 }.firstOrNull { !it.key.isBlackOrWhite }?.key ?: top.key
    }

    private class Candidate(val color: Rgb, val matches: Int, val count: Int)

    /**
     * Up to three colours that contrast with [background] and differ from each other, most
     * common first. Greys are tinted slightly and rank after real colours.
     */
    private fun accents(counts: Map<Rgb, Int>, background: Rgb): List<Rgb> {
        val candidates = counts
            .map { (color, count) ->
                val accent = color.withMinimumSaturation(0.15)
                Candidate(accent, counts[accent] ?: 0, count)
            }
            .filter { it.color.isDark != background.isDark && it.color.contrasts(background) }
            .sortedWith(
                compareByDescending<Candidate> { it.matches }
                    .thenByDescending { it.count }
                    .thenByDescending { it.color.argb },
            )
        val accents = mutableListOf<Rgb>()
        for (candidate in candidates) {
            if (accents.all { it.isDistinct(candidate.color) }) accents += candidate.color
            if (accents.size == 3) break
        }
        return accents
    }

    private data class Rgb(val red: Int, val green: Int, val blue: Int) {
        val argb: Int get() = 0xFF shl 24 or (red shl 16) or (green shl 8) or blue

        private val luminance: Double get() = 0.2126 * red + 0.7152 * green + 0.0722 * blue
        val isDark: Boolean get() = luminance < 127.5
        val isBlackOrWhite: Boolean get() = minOf(red, green, blue) > 232 || maxOf(red, green, blue) < 23
        private val isGray: Boolean get() = abs(red - green) < 8 && abs(red - blue) < 8

        fun contrasts(other: Rgb): Boolean {
            val (one, two) = luminance + 12.75 to other.luminance + 12.75
            return max(one, two) / min(one, two) > 1.6
        }

        fun isDistinct(other: Rgb): Boolean {
            val difference = maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue))
            return difference > 63 && !(isGray && other.isGray)
        }

        /** The colour with its HSV saturation raised to [minimum]; greys turn faintly red. */
        fun withMinimumSaturation(minimum: Double): Rgb {
            val highest = maxOf(red, green, blue).toDouble()
            val lowest = minOf(red, green, blue).toDouble()
            if (highest <= 0 || (highest - lowest) / highest >= minimum) return this
            val floor = highest * (1 - minimum)
            if (highest <= lowest) return Rgb(red, floor.toInt(), floor.toInt())
            // Keeps the hue: stretches the channels so the lowest one lands on `floor`.
            fun stretched(channel: Int) =
                (floor + (channel - lowest) / (highest - lowest) * (highest - floor)).toInt()
            return Rgb(stretched(red), stretched(green), stretched(blue))
        }
    }
}

/**
 * Turns a logo's colours into the match card's single flat colour: recognisably the team's,
 * vivid, and always dark enough for white text.
 *
 * Works in OKLCH, where lightness, strength and hue can be changed one at a time without a blue
 * turning purple or a red turning brown.
 */
object MatchCardColor {
    /** White text on the card has at least this contrast; a little over the 4.5 asked for. */
    const val MINIMUM_CONTRAST = 4.6

    /** Opaque ARGB, or null when the logo is black, white or grey. */
    fun fill(colors: LogoColors?): Int? {
        if (colors == null) return null
        // Most used first, so a small accent only wins when nothing bigger has a colour.
        val source = listOf(colors.background, colors.primary, colors.secondary, colors.detail)
            .map(Oklch::of)
            .firstOrNull { it.chroma > 0.045 } ?: return null
        var color = Oklch(
            // Navy and maroon would pass as black on a big card.
            lightness = max(source.lightness, 0.42),
            chroma = max(source.chroma, 0.125),
            hue = unmuddied(source.hue),
        )
        while (color.inGamut().contrastWithWhite() < MINIMUM_CONTRAST && color.lightness > 0.2) {
            color = color.copy(lightness = color.lightness - 0.005)
        }
        return color.inGamut().toArgb()
    }

    /**
     * Yellow dark enough for white text is olive. Gold turns to copper instead, and yellow-green
     * to a clean green.
     */
    private fun unmuddied(hue: Double): Double = when {
        hue >= 62 && hue < 112 -> 52 + (hue - 62) * 0.2
        hue >= 112 && hue < 142 -> 136 + (hue - 112) * 0.2
        else -> hue
    }

    private data class Oklch(
        val lightness: Double,
        val chroma: Double,
        /** Degrees. */
        val hue: Double,
    ) {
        /** The colour with just enough strength taken off to exist in sRGB. */
        fun inGamut(): Oklch {
            var color = this
            while (color.chroma > 0 && color.linearRgb().any { it < -0.0005 || it > 1.0005 }) {
                color = color.copy(chroma = max(0.0, color.chroma - 0.004))
            }
            return color
        }

        fun contrastWithWhite(): Double {
            val (red, green, blue) = linearRgb()
            return 1.05 / (0.2126 * red + 0.7152 * green + 0.0722 * blue + 0.05)
        }

        fun toArgb(): Int {
            val (red, green, blue) = linearRgb().map { linear ->
                val value = linear.coerceIn(0.0, 1.0)
                val encoded = if (value <= 0.0031308) value * 12.92 else 1.055 * value.pow(1 / 2.4) - 0.055
                (encoded * 255).roundToInt()
            }
            return 0xFF shl 24 or (red shl 16) or (green shl 8) or blue
        }

        private fun linearRgb(): List<Double> {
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
            fun of(argb: Int): Oklch {
                val (r, g, b) = listOf(16, 8, 0).map { linear((argb shr it and 0xFF) / 255.0) }
                val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
                val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
                val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
                val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
                val bAxis = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
                val degrees = atan2(bAxis, a) * 180 / PI
                return Oklch(
                    lightness = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
                    chroma = hypot(a, bAxis),
                    hue = if (degrees < 0) degrees + 360 else degrees,
                )
            }

            private fun linear(value: Double): Double =
                if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
    }
}
