package com.chefski.flank.data

import com.chefski.flank.data.api.VlrApiException
import com.chefski.flank.data.facts.TeamLogoDirectory
import com.chefski.flank.data.model.V3EntityMeta
import com.chefski.flank.data.model.V3GameStatus
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3MatchListMeta
import com.chefski.flank.data.model.V3MatchQuery
import com.chefski.flank.data.model.V3MatchSource
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.model.V3Response
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.data.api.FlankJson
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.LiveScorePolling
import com.chefski.flank.data.store.MatchDetailAutoRefresh
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class V3MatchApiTest {
    private val scheduledPayload = fixture("match-scheduled")
    private val livePayload = fixture("match-live")
    private val completedPayload = fixture("match-completed")

    private fun decodeDetail(json: String): V3Response<V3MatchDetail, V3EntityMeta> = decode(json)

    private fun scheduledAt(timestamp: String): V3MatchDetail =
        decodeDetail(scheduledPayload.replace("\"starts_at\": null", "\"starts_at\": \"$timestamp\"")).data

    @Test
    fun scheduledMatchDecodesNullableDetails() {
        val envelope = decodeDetail(scheduledPayload)

        assertEquals("3", envelope.apiVersion)
        assertEquals(712826, envelope.data.id)
        assertEquals(V3MatchStatus.Scheduled, envelope.data.status)
        assertNull(envelope.data.startsAt)
        assertNull(envelope.data.patch)
        assertTrue(envelope.data.games.isEmpty())
        assertEquals(2, envelope.data.teams.size)
        assertNull(envelope.data.teams[0].score)
    }

    @Test
    fun liveMatchDecodesPartialMapData() {
        val detail = decodeDetail(livePayload).data

        assertEquals(V3MatchStatus.Live, detail.status)
        val game = detail.games.single()
        assertNull(game.mapName)
        assertEquals(V3GameStatus.InProgress, game.status)
        assertEquals(6, game.score.team1)
        assertNull(game.score.team2)
        assertNull(game.players.team1[0].rating)
        assertEquals("Omen", game.players.team1[0].agent)
        assertTrue(game.rounds.isEmpty())
    }

    @Test
    fun completedMatchDecodesAllDetailSections() {
        val detail = decodeDetail(completedPayload).data

        assertEquals(V3MatchStatus.Completed, detail.status)
        assertEquals("13.01", detail.patch)
        assertEquals("Alpha pick Lotus; Beta pick Haven", detail.mapVetos)
        assertEquals("twitch", detail.streams.first().platform)
        assertEquals(1, detail.vods.first().mapNumber)
        val game = detail.games.first()
        assertEquals("Lotus", game.mapName)
        assertEquals(5, game.sideScores.team1.attack)
        assertEquals(242.0, game.players.team1.first().averageCombatScore)
        assertEquals("elim", game.rounds.first().methodCode)
        assertEquals(3, detail.economy.first().full.wins)
        assertEquals(1, detail.performance.advancedStats.first().multiKills.three)
        assertEquals(1, detail.performance.advancedStats.first().clutches.oneVsOne)
        assertEquals(644674, detail.headToHead.first().id)
    }

    @Test
    fun rfc3339TimestampWithFractionalSeconds() {
        assertEquals(Instant.ofEpochMilli(1_785_409_200_125), scheduledAt("2026-07-30T11:00:00.125Z").startsAt)
        assertEquals(Instant.ofEpochSecond(1_785_409_200), scheduledAt("2026-07-30T13:00:00+02:00").startsAt)
        assertThrows(SerializationException::class.java) { scheduledAt("tomorrow") }
    }

    @Test
    fun missingOptionalFieldsRemainNull() {
        val detail = decodeDetail(scheduledPayload).data

        assertNull(detail.statsId)
        assertNull(detail.dateText)
        assertNull(detail.format)
        assertNull(detail.event.stageSlug)
        assertNull(detail.teams[0].countryCode)
    }

    @Test
    fun invalidPayloadFailsDecoding() {
        val invalid = scheduledPayload.replace("\"id\": 712826", "\"id\": \"not-an-integer\"")
        assertNotEquals(scheduledPayload, invalid)
        assertThrows(IllegalArgumentException::class.java) { decodeDetail(invalid) }
    }

    @Test
    fun httpErrorPreservesStatusAndRetryability() = runBlocking {
        TestServer { response(code = 503) }.use { server ->
            val error = runCatching { server.client.fetchMatchList(V3MatchQuery.Results) }.exceptionOrNull()
            assertEquals(VlrApiException.HttpStatus(503), error)
            assertTrue((error as VlrApiException).isRetryable)
            assertEquals(listOf("/v3/matches?q=results"), server.targets)
        }
    }

    @Test
    fun invalidHttpPayloadReturnsDecodingError() = runBlocking {
        TestServer { response("""{"api_version":"3","data":{}}""") }.use { server ->
            val error = runCatching { server.client.fetchMatchList(V3MatchQuery.Upcoming) }.exceptionOrNull()
            assertTrue("Unexpected error: $error", error is VlrApiException.RequestFailed)
            assertTrue(error?.message.orEmpty().contains("could not be decoded"))
        }
    }

    @Test
    fun fetchMatchDetailSendsLightFlag() = runBlocking {
        TestServer { response(scheduledPayload) }.use { server ->
            val answer = server.client.fetchMatchDetail(712826, light = true)
            assertEquals(712826, answer.value.id)
            assertFalse(answer.isStale)
            assertEquals(listOf("/v3/matches/712826?light=true"), server.targets)

            val wrong = runCatching { server.client.fetchMatchDetail(1) }.exceptionOrNull()
            assertEquals("Another match's page isn't an answer", VlrApiException.InvalidResponse, wrong)
        }
    }

    @Test
    fun scheduledDetailPastItsStartUsesTheLiveTtl() {
        val scheduled = scheduledAt("2026-07-30T11:00:00Z")
        val startsAt = scheduled.startsAt!!

        assertFalse(scheduled.mayBeLive(startsAt.minusSeconds(60)))
        assertTrue(scheduled.mayBeLive(startsAt.plusSeconds(60)))
        assertFalse(decodeDetail(completedPayload).data.mayBeLive(startsAt))
        assertTrue(decodeDetail(livePayload).data.mayBeLive(startsAt))
    }

    @Test
    fun matchDetailAutoRefreshPolicy() {
        val now = Instant.ofEpochSecond(1_785_409_200)
        val live = decodeDetail(livePayload).data
        fun delay(detail: V3MatchDetail, finishedAt: Instant?, isFailing: Boolean = false, at: Instant = now) =
            MatchDetailAutoRefresh.delay(detail, finishedAt, isFailing, at)

        // Counted from when the last fetch finished; overdue refreshes run at once.
        assertEquals(20.seconds, delay(live, now.minusSeconds(10)))
        assertEquals(Duration.ZERO, delay(live, now.minusSeconds(300)))
        // Failing refreshes back off.
        assertEquals(110.seconds, delay(live, now.minusSeconds(10), isFailing = true))

        // A scheduled match waits for its start, then polls like a live one.
        val scheduled = scheduledAt("2026-07-30T11:00:00Z")
        val startsAt = scheduled.startsAt!!
        assertEquals(600.seconds, delay(scheduled, null, at = startsAt.minusSeconds(600)))
        assertEquals(25.seconds, delay(scheduled, startsAt, at = startsAt.plusSeconds(5)))

        assertNull(delay(decodeDetail(completedPayload).data, null))
        assertNull(
            "A scheduled match without a start time has nothing to wait for",
            delay(decodeDetail(scheduledPayload).data, null),
        )
    }

    @Test
    fun liveScorePollingBacksOffWhileFailing() {
        assertEquals(30.seconds, LiveScorePolling.interval(true, ListLoadState.Loaded))
        assertEquals(120.seconds, LiveScorePolling.interval(false, ListLoadState.Empty))
        assertEquals(120.seconds, LiveScorePolling.interval(true, ListLoadState.ShowingSaved("x", isOffline = true)))
        assertEquals(120.seconds, LiveScorePolling.interval(false, ListLoadState.Failed("x", retryable = true)))
    }

    @Test
    fun liveScorePollingRestartsWhenLiveMatchesArrive() {
        val launch = LiveScorePolling(isActive = true, hasLiveMatches = false, state = ListLoadState.Loading)
        val empty = LiveScorePolling(isActive = true, hasLiveMatches = false, state = ListLoadState.Empty)
        val live = LiveScorePolling(isActive = true, hasLiveMatches = true, state = ListLoadState.Loaded)

        assertEquals("Nothing live yet: the idle wait carries on", launch, empty)
        assertNotEquals(launch, live)
        assertEquals(30.seconds, live.interval)
        assertNotEquals(live, LiveScorePolling(isActive = false, hasLiveMatches = true, state = ListLoadState.Loaded))
    }

    @Test
    fun teamLogoDirectoryMatchesByIdThenName() {
        val directory = TeamLogoDirectory(
            decode<List<V3TeamRef>>(
                """
                [{"id": 2, "name": "Sentinels", "image": {"url": "https://owcdn.net/img/sen.png"}},
                 {"name": "Paper Rex", "image": {"url": "https://owcdn.net/img/prx.png"}},
                 {"id": 9, "name": "No Logo"}]
                """,
            ),
        )
        val rows = decode<List<V3TeamRef>>(
            """
            [{"id": 2, "name": "SEN (renamed)"}, {"name": "  paper rex "}, {"id": 9, "name": "No Logo"},
             {"name": "Unknown"}]
            """,
        )

        assertEquals("https://owcdn.net/img/sen.png", directory.image(rows[0])?.url)
        assertEquals("https://owcdn.net/img/prx.png", directory.image(rows[1])?.url)
        assertNull("Teams without a logo aren't recorded", directory.image(rows[2]))
        assertNull(directory.image(rows[3]))
    }

    @Test
    fun unknownEnumValuesDecodeAsUnknown() {
        val json = livePayload
            .replace("\"status\": \"live\"", "\"status\": \"postponed\"")
            .replace("\"status\": \"in_progress\"", "\"status\": \"paused\"")
        assertFalse("Fixture no longer contains the game status", json.contains("\"in_progress\""))

        val detail = decodeDetail(json).data

        assertEquals(V3MatchStatus.Unknown, detail.status)
        assertEquals(V3GameStatus.Unknown, detail.games.first().status)
    }

    @Test
    fun missingSectionsDecodeAsEmpty() {
        val detail = decodeDetail(
            """
            {"api_version": "3",
             "data": {
               "id": 1, "url": "https://www.vlr.gg/1/example", "status": "completed",
               "event": {"name": "Event"},
               "teams": [{"name": "Alpha"}, {"name": "Beta"}],
               "streams": null,
               "performance": null,
               "games": [{"id": 5, "number": 1, "status": "completed", "players": null, "score": null}]
             },
             "meta": {"id": 1}}
            """,
        ).data

        assertTrue(detail.streams.isEmpty())
        assertTrue(detail.headToHead.isEmpty())
        assertTrue(detail.performance.isEmpty)
        assertNull(detail.teams[0].image.url)
        assertNull(detail.event.image.url)
        val game = detail.games.single()
        assertTrue(game.players.team1.isEmpty())
        assertTrue(game.rounds.isEmpty())
        assertNull(game.score.team1)
        assertNull(game.sideScores.team1.attack)
    }

    @Test
    fun matchListToleratesNewValuesAndSurvivesCacheRoundTrip() {
        val response = decode<V3Response<List<V3Match>, V3MatchListMeta>>(
            """
            {"api_version": "3",
             "data": [
               {"id": 9, "source": "bracket", "url": "https://www.vlr.gg/9/example", "status": "delayed",
                "event": {"name": "Event", "image": {"url": null}},
                "teams": [{"name": "Alpha", "image": {}}, {"name": "Beta", "image": null}]}
             ],
             "meta": {"query": "something_new"}}
            """,
        )
        val match = response.data.single()
        assertEquals(V3MatchSource.Unknown, match.source)
        assertEquals(V3MatchStatus.Unknown, match.status)
        assertNull(match.display.relative)
        assertNull(match.secondTeam?.image?.url)
        assertTrue(response.meta.failedPages.isEmpty())

        // The offline cache encodes and re-decodes matches.
        assertEquals(response.data, decode<List<V3Match>>(FlankJson.encodeToString(response.data)))
        val detail = decodeDetail(completedPayload).data
        assertEquals(detail, decode<V3MatchDetail>(FlankJson.encodeToString(detail)))
    }
}
