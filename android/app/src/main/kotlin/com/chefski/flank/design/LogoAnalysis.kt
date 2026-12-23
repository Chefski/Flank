package com.chefski.flank.design

import android.graphics.Bitmap
import androidx.core.graphics.scale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The dominant colours of a logo, as packed RGB: the one it uses most, then up to three that
 * stand out against it.
 */
data class LogoColors(val background: Int, val primary: Int, val secondary: Int, val detail: Int)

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

/** Everything the app reads from a logo's pixels. [colors] is null when none are visible. */
data class LogoAnalysis(val colors: LogoColors?, val tone: LogoTone) {
    companion object {
        /** Tone is judged on a much smaller copy, which averages out fine detail. */
        private const val ToneSide = 32

        /** Slow enough to keep off the main thread. */
        fun of(bitmap: Bitmap): LogoAnalysis = LogoAnalysis(
            colors = LogoPalette.colors(bitmap.pixels()),
            tone = measureTone(bitmap.scale(ToneSide, ToneSide).pixels()),
        )

        private fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

        /** @param pixels ARGB, not premultiplied, so soft edges don't read as dark. */
        internal fun measureTone(pixels: IntArray): LogoTone {
            var opaque = 0
            var dark = 0
            var light = 0
            var saturation = 0.0
            for (pixel in pixels) {
                if (pixel ushr 24 <= 127) continue
                val red = (pixel shr 16 and 0xFF) / 255.0
                val green = (pixel shr 8 and 0xFF) / 255.0
                val blue = (pixel and 0xFF) / 255.0
                val highest = max(red, max(green, blue))
                val lowest = min(red, min(green, blue))
                val luminance = 0.2126 * red + 0.7152 * green + 0.0722 * blue
                opaque++
                if (highest > 0) saturation += (highest - lowest) / highest
                if (luminance < 0.28) dark++
                if (luminance > 0.85) light++
            }
            // A logo on an opaque square already carries its own contrast.
            if (opaque == 0 || opaque >= pixels.size * 0.92) return LogoTone.Balanced
            val meanSaturation = saturation / opaque
            return when {
                dark > opaque * 0.6 -> if (meanSaturation < 0.12) LogoTone.DarkMonochrome else LogoTone.DarkColored
                light > opaque * 0.75 && meanSaturation < 0.1 -> LogoTone.LightMonochrome
                else -> LogoTone.Balanced
            }
        }
    }
}

/** Picks a logo's dominant colours. */
internal object LogoPalette {
    fun colors(pixels: IntArray): LogoColors? {
        val counts = HashMap<Int, Int>()
        for (pixel in pixels) {
            if (pixel ushr 24 < 127) continue
            counts.merge(pixel and 0xFFFFFF, 1, Int::plus)
        }
        val background = background(counts) ?: return null
        val accents = accents(counts, background)
        val filler = if (background.isDark) 0xFFFFFF else 0x000000
        return LogoColors(
            background,
            accents.getOrElse(0) { filler },
            accents.getOrElse(1) { filler },
            accents.getOrElse(2) { filler },
        )
    }

    /**
     * The most common colour, passing over black and white for a real colour that covers at
     * least 30% as many pixels.
     */
    private fun background(counts: Map<Int, Int>): Int? {
        // The colour itself breaks ties, so a logo gets the same colours on every launch.
        val ranked = counts.entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenByDescending { it.key })
        val top = ranked.firstOrNull() ?: return null
        if (!top.key.isBlackOrWhite) return top.key
        return ranked.takeWhile { it.value > top.value * 0.3 }.firstOrNull { !it.key.isBlackOrWhite }?.key ?: top.key
    }

    private class Candidate(val color: Int, val matches: Int, val count: Int)

    /**
     * Up to three colours that contrast with [background] and differ from each other, most
     * common first. Greys are tinted slightly and rank after real colours.
     */
    private fun accents(counts: Map<Int, Int>, background: Int): List<Int> {
        val candidates = counts
            .map { (color, count) ->
                val accent = color.withMinimumSaturation(0.15)
                Candidate(accent, counts[accent] ?: 0, count)
            }
            .filter { it.color.isDark != background.isDark && it.color.contrastsWith(background) }
            .sortedWith(
                compareByDescending<Candidate> { it.matches }.thenByDescending { it.count }.thenByDescending { it.color },
            )
        val accents = ArrayList<Int>(3)
        for (candidate in candidates) {
            if (accents.all { it.isDistinctFrom(candidate.color) }) accents += candidate.color
            if (accents.size == 3) break
        }
        return accents
    }

    private val Int.red get() = this shr 16 and 0xFF
    private val Int.green get() = this shr 8 and 0xFF
    private val Int.blue get() = this and 0xFF
    private val Int.luminance get() = 0.2126 * red + 0.7152 * green + 0.0722 * blue
    private val Int.isDark get() = luminance < 127.5
    private val Int.isBlackOrWhite get() = minOf(red, green, blue) > 232 || maxOf(red, green, blue) < 23
    private val Int.isGray get() = abs(red - green) < 8 && abs(red - blue) < 8

    private fun Int.contrastsWith(other: Int): Boolean {
        val first = luminance + 12.75
        val second = other.luminance + 12.75
        return max(first, second) / min(first, second) > 1.6
    }

    private fun Int.isDistinctFrom(other: Int): Boolean {
        val difference = maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue))
        return difference > 63 && !(isGray && other.isGray)
    }

    /** The colour with its HSV saturation raised to [minimum]; greys turn faintly red. */
    private fun Int.withMinimumSaturation(minimum: Double): Int {
        val highest = maxOf(red, green, blue).toDouble()
        val lowest = minOf(red, green, blue).toDouble()
        if (highest <= 0 || (highest - lowest) / highest >= minimum) return this
        val floor = highest * (1 - minimum)
        if (highest <= lowest) return red shl 16 or (floor.toInt() shl 8) or floor.toInt()
        // Keeps the hue: stretches the channels so the lowest one lands on `floor`.
        fun stretched(channel: Int) = (floor + (channel - lowest) / (highest - lowest) * (highest - floor)).toInt()
        return stretched(red) shl 16 or (stretched(green) shl 8) or stretched(blue)
    }
}
