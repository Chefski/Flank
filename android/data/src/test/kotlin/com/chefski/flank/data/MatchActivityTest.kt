package com.chefski.flank.data

import com.chefski.flank.data.api.FlankJson
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.widget.FollowedMatch
import com.chefski.flank.data.widget.MatchActivityAttributes
import com.chefski.flank.data.widget.MatchActivityMap
import com.chefski.flank.data.widget.MatchActivityMapStatus
import com.chefski.flank.data.widget.MatchActivityPhase
import com.chefski.flank.data.widget.MatchActivityPlanner
import com.chefski.flank.data.widget.MatchActivityState
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MatchActivityTest {
    private val now = Instant.ofEpochSecond(1_800_000_000)

    // The contract with the server

    @Test
    fun readsAnUpdateWithFieldsThisVersionDoesNotKnow() {
        val state = decode<MatchActivityState>(
            """{"v": 2, "seq": 42, "phase": "live", "series": [1, 0], "map": {"n": 2}, "updatedAt": 1798016400}""",
        )
        assertEquals(MatchActivityPhase.Live, state.knownPhase)
        assertEquals(1 to 0, state.score)
        assertEquals(1_798_016_400, state.updatedAt)
    }

    @Test
    fun anUnknownPhaseIsStillReadable() {
        val state = decode<MatchActivityState>("""{"phase": "overtime", "updatedAt": 1}""")
        assertEquals(MatchActivityPhase.Unknown, state.knownPhase)
        assertNull(state.score)
    }

    @Test
    fun anUpdateNeedsItsPhaseAndTime() {
        for (json in listOf("""{"updatedAt": 1}""", """{"phase": "live"}""")) {
            assertThrows(json, IllegalArgumentException::class.java) { decode<MatchActivityState>(json) }
        }
    }

    @Test
    fun aMapWithLittleKnownAboutItDoesNotSpoilTheUpdate() {
        val maps = decode<MatchActivityState>(
            """{"phase": "live", "updatedAt": 1, "maps": [{}, {"name": "Haven", "status": "warmup", "score": [3]}]}""",
        ).maps.orEmpty()
        assertEquals(2, maps.size)
        assertNull(maps[1].knownStatus)
        assertNull(maps[1].rounds)
    }

    @Test
    fun aHalfScoreIsNoScore() {
        assertNull(MatchActivityState(phase = "live", series = listOf(1), updatedAt = 0).score)
    }

    @Test
    fun staysFarUnderTheSizeLimit() {
        val name = "ż".repeat(60)
        val team = MatchActivityAttributes.Team(Int.MAX_VALUE, name, name)
        val attributes = MatchActivityAttributes(Int.MAX_VALUE, name + name, 5, listOf(team, team))
        val state = MatchActivityState(
            phase = "scheduled",
            series = listOf(2, 2),
            maps = List(5) { MatchActivityMap("Fracture", listOf(13, 11), "played") },
            startsAt = Long.MAX_VALUE,
            updatedAt = Long.MAX_VALUE,
        )
        val size = (FlankJson.encodeToString(attributes) + FlankJson.encodeToString(state)).toByteArray().size
        assertTrue("A push message holds 4 KB: $size", size < 2048)
    }

    // From a match to what is shown

    @Test
    fun phaseFollowsTheMatch() {
        fun phase(status: String, startsIn: Long = 0) = state(status, startsIn).knownPhase
        assertEquals(MatchActivityPhase.Live, phase("live"))
        assertEquals(MatchActivityPhase.Ended, phase("completed"))
        assertEquals(MatchActivityPhase.Scheduled, phase("scheduled", startsIn = 600))
        assertEquals(MatchActivityPhase.Delayed, phase("scheduled", startsIn = -600))
        assertEquals(MatchActivityPhase.Unknown, phase("postponed"))
    }

    @Test
    fun keepsTheLastScoreWhenNewsComesWithoutOne() {
        val previous = MatchActivityState(phase = "live", series = listOf(1, 0), startsAt = 5, updatedAt = 1)
        val state = MatchActivityPlanner.state(detail("live", scores = "null"), previous, now)
        assertEquals(listOf(1, 0), state.series)
        assertEquals(1_800_000_000, state.updatedAt)

        assertTrue("A slower answer was overtaken", MatchActivityPlanner.isOvertaken(state, now.minusSeconds(5)))
        assertFalse(MatchActivityPlanner.isOvertaken(state, now))
    }

    @Test
    fun doesNotPassTheLastScoreOffAsTheFinalOne() {
        val previous = MatchActivityState(phase = "live", series = listOf(1, 1), updatedAt = 1)
        val state = MatchActivityPlanner.state(detail("completed", scores = "null"), previous, now)
        assertEquals(MatchActivityPhase.Ended, state.knownPhase)
        assertNull(state.series)
    }

    @Test
    fun mapsSayWhatWasPlayedWhatIsOnAndWhatIsNext() {
        val live = MatchActivityPlanner.state(detail("live", games = games), now = now)
        assertEquals(
            listOf(
                MatchActivityMap("Corrode", listOf(10, 13), "played"),
                MatchActivityMap("Abyss", listOf(8, 9), "live"),
                MatchActivityMap("Pearl", status = "next"),
            ),
            live.maps,
        )
        val ended = MatchActivityPlanner.state(detail("completed", games = games), now = now)
        assertEquals(MatchActivityMapStatus.Skipped, ended.maps?.last()?.knownStatus)
        assertNull("Before the maps are picked", state("live").maps)
    }

    @Test
    fun canBeFollowedFromAnHourBeforeUntilTheEnd() {
        fun canFollow(status: String, startsIn: Long) = MatchActivityPlanner.canFollow(detail(status, startsIn), now)
        assertFalse(canFollow("scheduled", startsIn = 2 * 3600))
        assertTrue(canFollow("scheduled", startsIn = 1800))
        assertTrue("Late to start", canFollow("scheduled", startsIn = -1800))
        assertTrue(canFollow("live", startsIn = -1800))
        assertFalse(canFollow("completed", startsIn = -7200))
    }

    @Test
    fun attributesNameTheTeams() {
        val attributes = MatchActivityPlanner.attributes(detail("live"))
        assertEquals(7, attributes.matchId)
        assertEquals(3, attributes.bestOf)
        assertEquals(listOf("Alpha Esports", "Team Beta"), attributes.teams.map { it.name })
        assertEquals("TBD", attributes.team(5).name)
    }

    @Test
    fun shortNames() {
        fun shortName(name: String, tag: String? = null) = MatchActivityAttributes.Team(name = name, tag = tag).shortName
        assertEquals("SEN", shortName("Sentinels", "SEN"))
        assertEquals("LIQU", shortName("Team Liquid"))
        assertEquals("100", shortName("100 Thieves", ""))
        assertEquals("TBD", shortName(""))
    }

    @Test
    fun statusSaysWhenUpdatesStopped() {
        fun text(state: MatchActivityState, isStale: Boolean) =
            state.statusText(bestOf = 3, isStale, ZoneOffset.UTC, Locale.UK, is24Hour = true)
        val live = MatchActivityState(phase = "live", series = listOf(1, 0), updatedAt = now.epochSecond)
        assertEquals("Live · Best of 3", text(live, isStale = false))
        assertEquals("Updates paused at 08:00", text(live, isStale = true))
        assertEquals("Final", text(live.copy(phase = "ended"), isStale = true))
        assertEquals("Starts at 08:10", text(live.copy(phase = "scheduled", startsAt = now.epochSecond + 600), isStale = false))

        assertFalse(live.isStale(now.plusSeconds(599)))
        assertTrue(live.isStale(now.plusSeconds(600)))
        assertFalse("A final score doesn't get old", live.copy(phase = "ended").isStale(now.plusSeconds(9_999)))
    }

    @Test
    fun aHiddenScoreTakesTheMapsWithIt() {
        val match = detail("live", games = games)
        fun followed(hidesScore: Boolean) = FollowedMatch.of(
            MatchActivityPlanner.attributes(match), MatchActivityPlanner.state(match, now = now), hidesScore, now,
            ZoneOffset.UTC, Locale.UK, is24Hour = true,
        )
        assertEquals("Alpha Esports 1, Team Beta 1, Live · Best of 3, Abyss 8 to 9", followed(hidesScore = false).spoken)
        val hidden = followed(hidesScore = true)
        assertNull(hidden.score)
        assertTrue(hidden.maps.isEmpty())
        assertEquals("Alpha Esports versus Team Beta, score hidden, Live · Best of 3", hidden.spoken)
    }

    private val games = """
        {"id": 1, "number": 1, "map_name": "Corrode", "status": "completed", "score": {"team1": 10, "team2": 13}},
        {"id": 2, "number": 2, "map_name": "Abyss", "status": "in_progress", "score": {"team1": 8, "team2": 9}},
        {"id": 3, "number": 3, "map_name": "Pearl", "status": "scheduled"}
    """

    private fun state(status: String, startsIn: Long = 0) =
        MatchActivityPlanner.state(detail(status, startsIn), now = now)

    private fun detail(status: String, startsIn: Long = 0, scores: String = "1", games: String = ""): V3MatchDetail = decode(
        """
        {"id": 7, "url": "/7", "status": "$status", "starts_at": "${now.plusSeconds(startsIn)}", "format": "Bo3",
         "event": {"name": "Champions"}, "games": [$games], "teams": [
           {"id": 1, "name": "Alpha Esports", "score": $scores}, {"id": 2, "name": "Team Beta", "score": $scores}]}
        """,
    )
}
