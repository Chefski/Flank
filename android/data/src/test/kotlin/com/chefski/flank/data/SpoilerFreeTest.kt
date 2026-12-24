package com.chefski.flank.data

import com.chefski.flank.data.facts.MatchFacts
import com.chefski.flank.data.facts.PageReveal
import com.chefski.flank.data.facts.SpoilerFreeVods
import com.chefski.flank.data.model.V2ProfileMatch
import com.chefski.flank.data.model.V2ProfileMatchTeam
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.prefs.InMemoryKeyValueStore
import com.chefski.flank.data.prefs.SpoilerGuard
import com.chefski.flank.data.prefs.SpoilerSetting
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpoilerFreeTest {
    private val preferences = InMemoryKeyValueStore()

    private fun guard() = SpoilerGuard(preferences)
    private fun SpoilerGuard.facts(facts: MatchFacts) = state.value.facts(facts)
    private fun SpoilerGuard.hidesResult(matchId: Int?) = state.value.hidesResult(matchId)

    // The setting

    @Test
    fun nothingIsHiddenUntilItIsTurnedOn() {
        val spoilers = guard()
        val facts = MatchFacts(match())
        assertFalse(spoilers.state.value.isOn)
        assertEquals(facts, spoilers.facts(facts))
    }

    @Test
    fun revealingAMatchLastsAndLeavesTheOthersHidden() {
        val spoilers = guard()
        spoilers.setOn(true)
        spoilers.reveal(1)

        val relaunched = guard()
        assertTrue(relaunched.state.value.isOn)
        assertFalse(relaunched.hidesResult(1))
        assertTrue(relaunched.hidesResult(2))
        assertTrue("An unknown match can't have been revealed", relaunched.hidesResult(null))
    }

    @Test
    fun turningItOnAgainStartsOver() {
        val spoilers = guard()
        spoilers.setOn(true)
        spoilers.reveal(1)
        spoilers.setOn(false)
        assertFalse(spoilers.hidesResult(2))
        spoilers.setOn(true)
        assertTrue(spoilers.hidesResult(1))
    }

    @Test
    fun aPageHidesItsResultsAgainAfterTheSwitchIsTurnedBackOn() {
        val spoilers = guard()
        var page = PageReveal()
        fun hidesResults() = page.hidesResults(spoilers.state.value)
        assertFalse(hidesResults())
        spoilers.setOn(true)
        assertTrue(hidesResults())
        page = page.shown(spoilers.state.value)
        assertFalse(hidesResults())
        spoilers.setOn(false)
        spoilers.setOn(true)
        assertTrue("Also when the page wasn't on screen to notice", hidesResults())
    }

    @Test
    fun aPageOnlyHidesMatchesThatWereNotRevealed() {
        val spoilers = guard()
        spoilers.setOn(true)
        spoilers.reveal(1)
        fun match(id: Int) = V2ProfileMatch(matchId = "$id", team1 = V2ProfileMatchTeam("A"), team2 = V2ProfileMatchTeam("B"))
        val state = spoilers.state.value
        assertFalse(PageReveal().hidesAny(listOf(match(1)), state))
        assertTrue(PageReveal().hidesAny(listOf(match(1), match(2)), state))
        assertFalse(PageReveal().shown(state).hidesAny(listOf(match(2)), state))
    }

    @Test
    fun onlyTheLatestRevealsAreKept() {
        val spoilers = guard()
        spoilers.setOn(true)
        for (id in 1..SpoilerGuard.REVEALED_LIMIT + 1) spoilers.reveal(id)
        assertEquals(SpoilerGuard.REVEALED_LIMIT, spoilers.state.value.revealedMatches.size)
        assertTrue(spoilers.hidesResult(1))
        assertFalse(spoilers.hidesResult(SpoilerGuard.REVEALED_LIMIT + 1))
    }

    @Test
    fun theWidgetsHearAboutItAtLaunchAndOnEveryChange() {
        val heard = mutableListOf<Boolean>()
        val spoilers = SpoilerGuard(preferences) { heard += it.isOn }
        spoilers.setOn(true)
        spoilers.setOn(true)
        spoilers.setOn(false)
        assertEquals(listOf(false, true, false), heard)
    }

    @Test
    fun followedMatchesHearAboutRevealedOnes() {
        var revealed = emptyList<Int>()
        val spoilers = SpoilerGuard(preferences) { revealed = it.revealedMatches }
        assertFalse("Never touched is off", SpoilerSetting.hidesScore(8, preferences))
        spoilers.setOn(true)
        spoilers.reveal(7)
        assertEquals(listOf(7), revealed)
        assertTrue(SpoilerSetting.isOn(preferences))
        assertFalse(SpoilerSetting.hidesScore(7, preferences))
        assertTrue(SpoilerSetting.hidesScore(8, preferences))
        spoilers.setOn(false)
        assertFalse(SpoilerSetting.hidesScore(8, preferences))
        assertTrue("Hidden when the setting can't be read", SpoilerSetting.hidesScore(7, null))
        assertTrue("Or was never saved", SpoilerSetting.hidesScore(7, InMemoryKeyValueStore()))
    }

    // What is left of a match

    @Test
    fun hiddenResultLeavesNoTrace() {
        val spoilers = guard()
        spoilers.setOn(true)
        val shown = MatchFacts(match())
        assertEquals(1, shown.leader)
        assertEquals(0, shown.loser)

        val hidden = spoilers.facts(shown)
        assertTrue(hidden.isResultHidden)
        assertFalse(hidden.hasScore)
        assertNull(hidden.loser)
        assertEquals("The card's colour must not follow the winner", 0, hidden.leader)
        val label = hidden.accessibilityLabel(Instant.EPOCH, ZoneOffset.UTC, Locale.UK, is24Hour = true)
        assertTrue(label, "result hidden" in label)
        assertFalse(label, "won" in label || "score" in label)
    }

    @Test
    fun liveMatchDoesNotSayWhichMapIsOn() {
        val live = MatchFacts(match(status = "live", statusText = "Map 3"))
        assertEquals("Map 3", live.currentMap)
        val spoilers = guard()
        spoilers.setOn(true)
        val hidden = spoilers.facts(live)
        assertNull(hidden.currentMap)
        assertEquals("Live", hidden.statusLine(Instant.EPOCH, ZoneOffset.UTC, Locale.UK, is24Hour = true))
    }

    @Test
    fun scheduledMatchHasNothingToHide() {
        val spoilers = guard()
        spoilers.setOn(true)
        assertFalse(spoilers.facts(MatchFacts(match(status = "scheduled"))).isResultHidden)
    }

    // Videos

    @Test
    fun seriesLengthDecidesWhichMapsAreCertain() {
        assertEquals(1, SpoilerFreeVods.certainMaps("Bo1"))
        assertEquals(2, SpoilerFreeVods.certainMaps("Bo2"))
        assertEquals(2, SpoilerFreeVods.certainMaps("Bo3"))
        assertEquals(3, SpoilerFreeVods.certainMaps("Bo5"))
        assertEquals(1, SpoilerFreeVods.certainMaps(null))
        assertFalse(SpoilerFreeVods.mayHideSome("Bo2"))
        assertTrue(SpoilerFreeVods.mayHideSome("Bo3"))
        assertTrue(SpoilerFreeVods.mayHideSome(null))
    }

    @Test
    fun aCloseSeriesListsTheSameVideosAsAQuickOne() {
        assertEquals(2, SpoilerFreeVods.safe(detail(listOf("Corrode", "Abyss"))).size)
        assertEquals(listOf("Corrode", "abyss "), safeNames(detail(listOf("Corrode", "abyss ", "Pearl"))))
    }

    @Test
    fun videosWithoutAMapAreOnlyListedAlone() {
        assertEquals(1, SpoilerFreeVods.safe(detail(listOf("Full match"))).size)
        assertTrue(SpoilerFreeVods.safe(detail(listOf("Part 1", "Part 2", "Part 3"))).isEmpty())
    }

    @Test
    fun aVideoOfAMapMissingFromTheMatchIsNotListedWithOthers() {
        // Pearl was the decider, but the match came without it.
        val match = detail(listOf("Corrode", "Abyss", "Pearl"), maps = listOf("Corrode", "Abyss"))
        assertEquals(listOf("Corrode", "Abyss"), safeNames(match))
    }

    @Test
    fun aMapWithoutANumberIsNotTakenForTheFirst() {
        val match = detail(listOf("Corrode", "Pearl"), maps = listOf("Corrode", "Pearl"), numbers = listOf(1, 0))
        assertEquals(listOf("Corrode"), safeNames(match))
    }

    @Test
    fun everyVideoIsListedWhenTheSeriesCannotEndEarly() {
        assertEquals(2, SpoilerFreeVods.safe(detail(listOf("Part 1", "Part 2"), format = "Bo2")).size)
    }

    private fun safeNames(detail: V3MatchDetail) = SpoilerFreeVods.safe(detail).map { it.name }

    private fun match(status: String = "completed", statusText: String = ""): V3Match = decode(
        """
        {"id": 7, "source": "results", "url": "/7", "status": "$status", "status_text": "$statusText",
         "event": {"name": "Champions"}, "teams": [
           {"id": 1, "name": "Alpha", "score": 1, "is_winner": false},
           {"id": 2, "name": "Beta", "score": 2, "is_winner": true}]}
        """,
    )

    private fun detail(
        vods: List<String>,
        maps: List<String> = listOf("Corrode", "Abyss", "Pearl"),
        numbers: List<Int> = listOf(1, 2, 3),
        format: String = "Bo3",
    ): V3MatchDetail {
        val games = maps.withIndex().joinToString(",") { (index, name) ->
            """{"id": ${index + 1}, "number": ${numbers[index]}, "map_name": "$name", "status": "completed"}"""
        }
        val videos = vods.joinToString(",") { """{"name": "$it", "url": "https://youtu.be/1", "platform": "youtube"}""" }
        return decode(
            """
            {"id": 7, "url": "/7", "status": "completed", "format": "$format", "event": {"name": "Champions"},
             "teams": [], "games": [$games], "vods": [$videos]}
            """,
        )
    }
}
