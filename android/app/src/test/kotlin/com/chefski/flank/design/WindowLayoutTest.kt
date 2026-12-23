package com.chefski.flank.design

import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowLayoutTest {
    private fun fold(left: Int, top: Int, right: Int, bottom: Int, isVertical: Boolean, isBent: Boolean = false) =
        Fold(DpRect(left.dp, top.dp, right.dp, bottom.dp), isVertical, isBent)

    @Test
    fun `a phone shows one page over the dock`() {
        val layout = WindowLayout.of(412.dp, 915.dp, null)
        assertFalse(layout.isSplit)
        assertEquals(DockPlace.Bottom, layout.dock)
    }

    @Test
    fun `an open foldable splits at the fold`() {
        val layout = WindowLayout.of(852.dp, 883.dp, fold(426, 0, 426, 883, isVertical = true))
        assertEquals(426.dp, layout.listWidth)
        assertEquals(0.dp, layout.paneGap)
        assertEquals(DockPlace.Bottom, layout.dock)
    }

    @Test
    fun `nothing is put under a hinge that hides part of the display`() {
        val layout = WindowLayout.of(1114.dp, 720.dp, fold(540, 0, 574, 720, isVertical = true, isBent = true))
        assertEquals(540.dp, layout.listWidth)
        assertEquals(34.dp, layout.paneGap)
    }

    @Test
    fun `a hinge far to one side never runs through a list or its page`() {
        val layout = WindowLayout.of(800.dp, 720.dp, fold(290, 0, 324, 720, isVertical = true))
        assertFalse(layout.isSplit)
        assertTrue("A flat fold without a gap hides nothing", WindowLayout.of(800.dp, 720.dp, fold(290, 0, 290, 720, isVertical = true)).isSplit)
    }

    @Test
    fun `a fold across the middle doesn't split the list from its page`() {
        val layout = WindowLayout.of(700.dp, 840.dp, fold(0, 420, 700, 420, isVertical = false, isBent = true))
        assertFalse(layout.isSplit)
        assertEquals(420.dp, layout.tabletopFold?.top)
    }

    @Test
    fun `only a bent fold makes a tabletop`() {
        assertNull(WindowLayout.of(700.dp, 840.dp, fold(0, 420, 700, 420, isVertical = false)).tabletopFold)
        assertNull(WindowLayout.of(852.dp, 883.dp, fold(426, 0, 426, 883, isVertical = true, isBent = true)).tabletopFold)
    }

    @Test
    fun `a phone on its side has the dock at its side and no split`() {
        val layout = WindowLayout.of(780.dp, 360.dp, null)
        assertEquals(DockPlace.Side, layout.dock)
        assertFalse(layout.isSplit)
    }

    @Test
    fun `a tablet gives the list a readable share`() {
        val layout = WindowLayout.of(1280.dp, 800.dp, null)
        assertTrue(layout.isSplit)
        assertEquals(420.dp, layout.listWidth)
    }

    @Test
    fun `half of a small foldable is too narrow for a list`() {
        val layout = WindowLayout.of(600.dp, 700.dp, fold(300, 0, 300, 700, isVertical = true))
        assertFalse(layout.isSplit)
    }
}
