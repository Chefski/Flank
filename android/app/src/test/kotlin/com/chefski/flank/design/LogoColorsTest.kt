package com.chefski.flank.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LogoColorsTest {
    private fun colors(vararg rgb: Int) = LogoColors(rgb[0], rgb.getOrElse(1) { 0 }, rgb.getOrElse(2) { 0 }, rgb.getOrElse(3) { 0 })
    private fun contrastWithWhite(color: Color) = 1.05f / (color.luminance() + 0.05f)

    /** Pixels of a logo: [count] of each colour, and see-through ones up to a full 32 × 32. */
    private fun logo(vararg parts: Pair<Int, Int>) = IntArray(1024).also { pixels ->
        var next = 0
        for ((color, count) in parts) repeat(count) { pixels[next++] = color or (0xFF shl 24) }
    }

    @Test
    fun `white text reads on every card`() {
        val hues = (0 until 360 step 5).map { android.graphics.Color.HSVToColor(floatArrayOf(it.toFloat(), 1f, 1f)) and 0xFFFFFF }
        for (rgb in hues + listOf(0xFFFF00, 0x00FF00, 0x00FFFF, 0xFFD700, 0x000080, 0x800000)) {
            val fill = MatchCardColor.fill(colors(rgb))
            assertNotNull("No colour for ${rgb.toString(16)}", fill)
            assertTrue("Too light: ${rgb.toString(16)}", contrastWithWhite(fill!!) >= 4.5f)
        }
    }

    @Test
    fun `a logo without a colour has no card colour`() {
        assertNull(MatchCardColor.fill(colors(0x000000, 0xFFFFFF, 0x808080, 0x222222)))
        assertNull(MatchCardColor.fill(null))
    }

    @Test
    fun `the first real colour wins over black and white`() {
        val fill = MatchCardColor.fill(colors(0xFFFFFF, 0x111111, 0xE4002B))!!
        assertTrue(fill.red > 0.5f && fill.green < 0.3f && fill.blue < 0.4f)
    }

    @Test
    fun `gold turns to copper instead of olive`() {
        val fill = MatchCardColor.fill(colors(0xFFD700))!!
        assertTrue(fill.red > fill.green * 1.5f)
    }

    @Test
    fun `tones tell which logos disappear on which surface`() {
        assertEquals(LogoTone.DarkMonochrome, LogoAnalysis.measureTone(logo(0x101010 to 500)))
        assertEquals(LogoTone.LightMonochrome, LogoAnalysis.measureTone(logo(0xFAFAFA to 500)))
        assertEquals(LogoTone.DarkColored, LogoAnalysis.measureTone(logo(0x0A0A30 to 400, 0xE4002B to 100)))
        assertEquals(LogoTone.Balanced, LogoAnalysis.measureTone(logo(0xFF9A3D to 500)))
    }

    @Test
    fun `a solid square brings its own contrast`() {
        assertEquals(LogoTone.Balanced, LogoAnalysis.measureTone(logo(0x000000 to 1024)))
    }

    @Test
    fun `the most used real colour comes first`() {
        val colors = LogoPalette.colors(logo(0xFFFFFF to 400, 0xE4002B to 200, 0x0000FF to 20))!!
        assertEquals(0xE4002B, colors.background)
    }

    @Test
    fun `an empty picture has no colours`() {
        assertNull(LogoPalette.colors(IntArray(1024)))
    }
}
