package com.chefski.flank.data

import com.chefski.flank.data.api.FlankJson
import com.chefski.flank.data.api.VlrApiException
import com.chefski.flank.data.facts.ReplayAliveCount
import com.chefski.flank.data.facts.ReplayEventText
import com.chefski.flank.data.facts.ReplayFrame
import com.chefski.flank.data.facts.ReplayPlace
import com.chefski.flank.data.facts.ReplayTeamInfo
import com.chefski.flank.data.facts.spikePlace
import com.chefski.flank.data.model.MatchReplay
import com.chefski.flank.data.model.MatchReplayEnvelope
import com.chefski.flank.data.model.ReplayArmor
import com.chefski.flank.data.model.ReplayEventKind
import com.chefski.flank.data.model.ReplayPoint
import com.chefski.flank.data.model.ReplayPosition
import com.chefski.flank.data.model.ReplayRound
import com.chefski.flank.data.model.ReplayScore
import com.chefski.flank.data.model.ReplayTeamSlot
import com.chefski.flank.data.model.SavedMatchReplay
import com.chefski.flank.data.store.ListCache
import com.chefski.flank.data.store.MatchReplayState
import com.chefski.flank.data.store.MatchReplayStore
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MatchReplayTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Serializable
    private class Body(val status: String, val data: MatchReplayEnvelope)

    private fun decodeReplay(json: String): MatchReplay {
        val body = decode<Body>(json)
        assertEquals("success", body.status)
        return body.data.segments.first()
    }

    /** Trimmed from a real answer: ZEXAR ESPORTS vs SIGN Esports on Sunset, rounds 1, 13 and 15. */
    private val logs = fixture("replay-logs")
    private val replay = decodeReplay(logs)

    private fun replayJson(x: Double, y: Double) = """
        {"status": "success", "data": {"segments": [{"rounds": [
          {"round": 1, "events": [{"type": "plant", "pos": {"x": $x, "y": $y}}]}
        ]}]}}
    """

    @Test
    fun realLogsPayloadDecodes() {
        assertEquals("793796", replay.matchId)
        assertEquals("298328", replay.gameId)
        assertEquals("sunset", replay.map)
        assertEquals("ZEXAR ESPORTS", replay.teams.team1?.name)
        assertEquals("SGN", replay.teams.team2?.tag)
        assertEquals(listOf(1, 13, 15), replay.rounds.map { it.number })

        val first = replay.rounds[0]
        assertEquals(ReplayTeamSlot.Team2, first.winner)
        assertEquals(ReplayTeamSlot.Team1, first.attackingSide)
        assertEquals(ReplayScore(0, 1), first.score)
        assertEquals("Time expired", first.endReason)
        assertEquals(ReplayRound.Phase.FirstHalf, first.phase)
        assertEquals(10, first.economy.size)
        assertEquals(5, first.buys(ReplayTeamSlot.Team1).size)
        assertEquals("fluxx", first.economy[2].player)
        assertEquals("chamber", first.economy[2].agent)
        assertEquals(800, first.economy[2].spent)
        assertEquals(ReplayArmor.None, first.economy[2].armor)
        assertEquals("chamber", first.agentsByPlayer["fluxx"])

        val kill = first.events[0]
        assertEquals(ReplayEventKind.Kill, kill.kind)
        assertEquals("0:21", kill.time)
        assertEquals("fluxx", kill.player)
        assertEquals(ReplayTeamSlot.Team1, kill.slot)
        assertEquals("Garv", kill.victim)
        assertEquals(ReplayTeamSlot.Team2, kill.victimSlot)
        assertEquals("Headhunter", kill.source)
        assertEquals(ReplayPoint(716.1, 670.3), kill.position)
        assertEquals(ReplayPoint(678.6, 785.6), kill.origin)
        assertEquals("tricky", kill.positions.first().player)
        // Older servers send the facing angle as `hp`.
        assertEquals(180.0, kill.positions.first().facing)
        assertNull(kill.headshot)
        assertFalse(kill.isSpikeKill)

        val secondHalf = replay.rounds[1]
        assertEquals(ReplayRound.Phase.SecondHalf, secondHalf.phase)
        assertEquals(ReplayTeamSlot.Team2, secondHalf.attackingSide)
        val plant = secondHalf.events.last()
        assertEquals(ReplayEventKind.Plant, plant.kind)
        assertEquals("A", plant.site)
        assertNull(plant.victim)

        assertEquals(listOf("Garv", "tricky"), replay.rounds[2].events.filter { it.isSpikeKill }.map { it.victim })
        assertEquals(1024.0, replay.canvasSize)
    }

    @Test
    fun malformedValuesDegradeInsteadOfFailing() {
        val replay = decodeReplay(
            """
            {"status": "success", "data": {"status": 200, "segments": [{
              "match_id": 1, "game_id": "2", "map": "", "teams": {},
              "rounds": [
                {"round": null, "events": []},
                "not a round",
                {"round": 3.0, "score": 7, "economy": {}, "events": null},
                {"round": 3, "winner": "team1"},
                {"round": "2", "score": {}, "winner": "", "attacking_side": "team9",
                 "economy": [{"player": "a", "team": "1", "armor": "shiny", "credits": 1e40}, 7],
                 "events": [{"type": "boom", "t": "1:40"},
                            {"type": "kill", "pos": [1, 2], "positions": null, "headshot": "maybe"},
                            {"type": "kill", "positions": [3, {"player": 5, "x": "1.5", "y": true}]}]}
              ]
            }]}}
            """,
        )

        assertEquals("1", replay.matchId)
        assertNull(replay.teams.team1)
        assertEquals("A round without a number is dropped, and so is a repeated one", listOf(2, 3), replay.rounds.map { it.number })
        assertEquals(ReplayRound(number = 3), replay.rounds[1])
        val round = replay.rounds[0]
        assertEquals(ReplayTeamSlot.Unknown, round.winner)
        assertEquals(ReplayTeamSlot.Unknown, round.attackingSide)
        assertNull(round.score.team1)
        val buy = round.economy.single()
        assertEquals(ReplayTeamSlot.Team1, buy.slot)
        assertEquals(ReplayArmor.Unknown, buy.armor)
        assertNull(buy.credits)
        assertEquals(
            listOf(ReplayEventKind.Unknown, ReplayEventKind.Kill, ReplayEventKind.Kill),
            round.events.map { it.kind },
        )
        assertNull(round.events[1].position)
        assertNull(round.events[1].headshot)
        assertTrue(round.events[1].positions.isEmpty())
        assertEquals(listOf(ReplayPosition(player = "5", x = 1.5)), round.events[2].positions)
    }

    @Test
    fun emptySegmentsAndCanvasDetection() {
        assertTrue(decode<MatchReplayEnvelope>("""{"status": 200}""").segments.isEmpty())
        assertNull("No usable coordinates means no plot", MatchReplay(rounds = listOf(ReplayRound(1))).canvasSize)

        assertEquals(1.0, decodeReplay(replayJson(0.4, 0.9)).canvasSize)
        // Some maps (Abyss) run past vlr.gg's nominal 1024 canvas; the canvas grows to fit
        // instead of dropping the whole plot.
        assertEquals(1150.0, decodeReplay(replayJson(1149.6, 749.2)).canvasSize)
        assertNull(decodeReplay(replayJson(-5.0, 10.0)).canvasSize)
    }

    @Test
    fun replaySurvivesCacheRoundTrip() = runBlocking {
        val cache = ListCache(folder.root)
        cache.save(replay, "replay.793796.298328")
        assertEquals(replay, cache.load<MatchReplay>("replay.793796.298328"))
    }

    @Test
    fun fetchUsesLogsPathAndGameId() = runBlocking {
        TestServer { response(logs) }.use { server ->
            assertEquals(3, server.client.fetchMatchReplay(793796, 298328)?.rounds?.size)
            assertEquals(listOf("/v2/match/793796/logs?game_id=298328"), server.targets)
        }
    }

    @Test
    fun facingDecodesFromNewKeyBeforeLegacyHp() {
        val position = decode<ReplayPosition>("""{"player": "a", "team": 1, "x": 1, "y": 2, "hp": 90, "facing": 271.5}""")
        assertEquals(271.5, position.facing)
        assertEquals(position, decode<ReplayPosition>(FlankJson.encodeToString(position)))
    }

    @Test
    fun failedRefreshKeepsSavedReplayVisible() = runBlocking {
        val cache = ListCache(folder.root)
        // Saved while the map was in progress, so it is refreshed.
        cache.save(SavedMatchReplay(replay, Instant.now(), isComplete = false), "replay.1.2")

        val store = MatchReplayStore(1, 2, isMapInProgress = false, cache = cache) { _, _ ->
            throw VlrApiException.HttpStatus(503)
        }
        store.load()

        val shown = store.state.value as MatchReplayState.Loaded
        assertEquals(replay, shown.replay)
        // A server error isn't blamed on the connection.
        assertEquals(false, shown.refreshFailure?.isOffline)
        assertEquals(VlrApiException.HttpStatus(503).message, shown.refreshFailure?.message)
    }

    @Test
    fun completedMapReusesRecentSavedReplay() = runBlocking {
        val cache = ListCache(folder.root)
        val savedAt = Instant.ofEpochSecond(1_800_000_000)
        cache.save(SavedMatchReplay(replay, savedAt, isComplete = true), "replay.1.2")
        var loads = 0
        fun store(isMapInProgress: Boolean) =
            MatchReplayStore(1, 2, isMapInProgress, cache, TestClock(savedAt.plusSeconds(600))) { _, _ ->
                loads += 1
                replay
            }

        val recent = store(isMapInProgress = false)
        recent.load()
        assertEquals("A finished map's recent copy is used as is", 0, loads)
        assertEquals(MatchReplayState.Loaded(replay), recent.state.value)

        recent.load(force = true)
        assertEquals("Pull to refresh always reloads", 1, loads)

        store(isMapInProgress = true).load()
        assertEquals("A map still being played always refreshes", 2, loads)
    }

    @Test
    fun savedReplayRefreshRules() {
        val savedAt = Instant.ofEpochSecond(1_800_000_000)
        val complete = SavedMatchReplay(replay, savedAt, isComplete = true)
        val partial = complete.copy(isComplete = false)

        assertFalse(complete.needsRefresh(mapInProgress = false, now = savedAt.plusSeconds(3599)))
        assertTrue(complete.needsRefresh(mapInProgress = false, now = savedAt.plusSeconds(3600)))
        assertTrue(complete.needsRefresh(mapInProgress = true, now = savedAt))
        assertTrue("A copy saved mid-map misses rounds", partial.needsRefresh(mapInProgress = false, now = savedAt))
    }

    @Test
    fun replayWithoutRoundsShowsEmptyState() = runBlocking {
        val store = MatchReplayStore(1, 3, isMapInProgress = false, cache = ListCache(folder.root)) { _, _ -> null }
        store.load()
        assertEquals(MatchReplayState.Empty, store.state.value)
    }

    @Test
    fun roundsReadLikeWhatHappened() {
        val info = ReplayTeamInfo(replay, emptyList())
        val round = replay.rounds[1]
        assertEquals("SGN won round 13 · Elimination", info.outcome(round))
        assertEquals("Defence", info.side(ReplayTeamSlot.Team1, round))
        assertEquals("tricky planted on A", ReplayEventText.summary(round.events.last()))
        assertEquals(
            "0:12, Deadly10, SIGN Esports, killed GhostyXD, ZEXAR ESPORTS with Ghost",
            ReplayEventText.spoken(round.events.first(), info),
        )
        assertEquals("Garv killed by the spike", ReplayEventText.summary(replay.rounds[2].events[1]))
        // The buys were trimmed to one team's two players; the other side counts as five.
        assertEquals(listOf(ReplayAliveCount(1, 5), ReplayAliveCount(1, 5)), ReplayAliveCount.after(round))
        assertNull(round.spikePlace(0))
        assertEquals(ReplayPlace(841.3, 323.4), round.spikePlace(1))
    }

    @Test
    fun whoeverFallsOffTheMapDoesNotSqueezeTheOthers() {
        val frame = ReplayFrame.of(replay)
        assertNotNull(frame)
        val events = replay.rounds[0].events
        val fallen = events[0].copy(positions = events[0].positions + ReplayPosition("x", 1, 500.0, 9_000.0))
        val withFall = replay.copy(
            rounds = listOf(replay.rounds[0].copy(events = listOf(fallen) + events.drop(1))) + replay.rounds.drop(1),
        )
        assertEquals(frame, ReplayFrame.of(withFall))
    }
}
