package com.chefski.flank.nav

import androidx.compose.runtime.saveable.SaverScope
import com.chefski.flank.design.FlankTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NavigatorTest {
    private val navigator = Navigator()
    private val Navigator.open get() = pages(tab).map { it.page.id }

    @Test
    fun `pages stack up and go back one by one`() {
        navigator.openFromList(Page.Match(1))
        navigator.open(Page.Team(2, "NRG"))
        assertEquals(listOf("match-1", "team-2"), navigator.open)
        navigator.back()
        assertEquals(listOf("match-1"), navigator.open)
    }

    @Test
    fun `a page from the list takes the place of what was open beside it`() {
        navigator.openFromList(Page.Match(1))
        navigator.open(Page.Team(2, "NRG"))
        navigator.openFromList(Page.Match(3))
        assertEquals(listOf("match-3"), navigator.open)
    }

    @Test
    fun `a second tap on the same row does nothing`() {
        navigator.openFromList(Page.Match(1))
        val first = navigator.pages(FlankTab.Matches).single()
        navigator.openFromList(Page.Match(1))
        assertEquals(first, navigator.pages(FlankTab.Matches).single())
        navigator.open(Page.Team(2, "NRG"))
        navigator.open(Page.Team(2, "NRG"))
        assertEquals(listOf("match-1", "team-2"), navigator.open)
    }

    @Test
    fun `every tab keeps its own pages`() {
        navigator.openFromList(Page.Match(1))
        navigator.select(FlankTab.Events)
        navigator.openFromList(Page.Event(5, "Masters"))
        assertEquals(listOf("event-5"), navigator.open)
        navigator.select(FlankTab.Matches)
        assertEquals(listOf("match-1"), navigator.open)
    }

    @Test
    fun `tapping the tab that is showing goes back to its list`() {
        navigator.openFromList(Page.Match(1))
        navigator.open(Page.Team(2, "NRG"))
        navigator.select(FlankTab.Matches)
        assertEquals(emptyList<String>(), navigator.open)
    }

    @Test
    fun `a match from a notification opens on the Matches tab, again and again`() {
        navigator.select(FlankTab.News)
        navigator.openFromOutside(Page.Match(7))
        assertEquals(FlankTab.Matches, navigator.tab)
        assertEquals(listOf("match-7"), navigator.open)
        val first = navigator.pages(FlankTab.Matches).single()
        navigator.openFromOutside(Page.Match(7))
        assertNotEquals(first, navigator.pages(FlankTab.Matches).single())
    }

    @Test
    fun `the place is kept when the system ends the app`() {
        navigator.select(FlankTab.Rankings)
        navigator.openFromList(Page.RankedTeam("LOUD", "https://logo", "Brazil", "1"))
        navigator.open(Page.Replay(1, 2, 13))
        val saved = with(Navigator.Saver) { SaverScope { true }.save(navigator) }!!
        val restored = Navigator.Saver.restore(saved)!!
        assertEquals(FlankTab.Rankings, restored.tab)
        assertEquals(navigator.pages(FlankTab.Rankings).toList(), restored.pages(FlankTab.Rankings).toList())
    }

    @Test
    fun `picking another tab is a new visit, closing a page is not`() {
        navigator.select(FlankTab.Rankings)
        val first = navigator.visit
        navigator.openFromList(Page.Team(2, "NRG"))
        navigator.back()
        navigator.select(FlankTab.Rankings)
        assertEquals(first, navigator.visit)
        navigator.select(FlankTab.News)
        navigator.select(FlankTab.Rankings)
        assertNotEquals(first, navigator.visit)
    }

    @Test
    fun `an unreadable saved place starts over`() {
        assertEquals(FlankTab.Matches, Navigator.Saver.restore("{\"tab\":\"Gone\"}")!!.tab)
    }
}
