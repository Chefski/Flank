package com.chefski.flank.data

import com.chefski.flank.data.api.ApiAnswer
import com.chefski.flank.data.facts.MatchOutcome
import com.chefski.flank.data.facts.RosterGroup
import com.chefski.flank.data.facts.TeamFixtureFacts
import com.chefski.flank.data.facts.TeamFixtureSchedule
import com.chefski.flank.data.facts.TeamMapPercent
import com.chefski.flank.data.facts.TeamTransfer
import com.chefski.flank.data.facts.countdownText
import com.chefski.flank.data.facts.day
import com.chefski.flank.data.facts.eventLine
import com.chefski.flank.data.facts.outcome
import com.chefski.flank.data.facts.resultText
import com.chefski.flank.data.facts.shortPlacement
import com.chefski.flank.data.facts.stage
import com.chefski.flank.data.model.TeamProfileSection
import com.chefski.flank.data.model.V2EventPlacement
import com.chefski.flank.data.model.V2ProfileCollection
import com.chefski.flank.data.model.V2ProfileMatch
import com.chefski.flank.data.model.V2TeamFixture
import com.chefski.flank.data.model.V2TeamGroupedRoster
import com.chefski.flank.data.model.V2TeamMapStat
import com.chefski.flank.data.model.V2TeamRating
import com.chefski.flank.data.model.V2TeamTransaction
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.store.MatchDetailRepository
import com.chefski.flank.data.store.TeamMapStatsRange
import com.chefski.flank.data.store.TeamScheduleStore
import com.chefski.flank.data.store.TeamSectionState
import com.chefski.flank.data.store.TeamSectionsStore
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeamSectionsTest {
    private val zone = ZoneId.of("Europe/Warsaw")

    private fun fixture(id: String, date: String?): V2TeamFixture = decode(
        """
        {"match_id": "$id", "date": ${date?.let { "\"$it\"" }}, "team1": {"name": "A"}, "team2": {"name": "B"}}
        """,
    )

    @Test
    fun formatsTeamRecord() {
        fun record(streak: String) = decode<V2TeamRating>("""{"rank": "3", "streak": "$streak"}""").record
        assertEquals("103–61", record("103W 61L"))
        assertEquals("103–61", record("103W61L"))
        assertEquals("4W", record("4W"))
        assertNull(record(""))
        assertEquals(0.75, V2TeamRating(streak = "3W 1L").winRate)
        assertNull(V2TeamRating(streak = "0W 0L").winRate)
    }

    @Test
    fun decodesScheduleStatsRosterAndTransactions() {
        val fixture = decode<V2ProfileCollection<V2TeamFixture>>(
            """
            {"status": 200, "segments": [{"match_id": "793778", "url": "https://www.vlr.gg/793778/a-vs-b",
              "event": "LR1", "date": "2026/11/24", "time": "10:00 am", "eta": "",
              "team1": {"name": "FunPlus Phoenix", "tag": "FPX", "logo": "https://owcdn.net/img/a.png"},
              "team2": {"name": "KeepBest Gaming", "tag": "KBG", "logo": ""}}]}
            """,
        ).segments.single()
        assertEquals(793778, fixture.numericId)
        assertEquals("KeepBest Gaming", fixture.team2.name)

        val stats = decode<V2ProfileCollection<V2TeamMapStat>>(
            """
            {"status": 200, "segments": [{"map": "Bind", "games": 83, "win_pct": "64%", "wins": 53, "losses": 30,
              "atk_first": 37, "def_first": 45, "atk_rwin_pct": "57%", "atk_rw": 455, "atk_rl": 348,
              "def_rwin_pct": "56%", "def_rw": 480, "def_rl": 383}]}
            """,
        ).segments.single()
        assertEquals(53, stats.wins)
        assertEquals(455, stats.attackRoundsWon)

        val roster = decode<V2ProfileCollection<V2TeamGroupedRoster>>(
            """
            {"status": 200, "segments": [{"active": [{"id": "20140", "url": "", "alias": "vora", "real_name": "Jordan",
              "avatar": "", "country": "ca", "is_captain": true, "role": "", "is_staff": false},
              {"alias": "boss", "role": "head coach"}, {"alias": "spare", "role": "stand-in"}],
              "staff": null, "former": [{"id": "1", "alias": "old", "date_joined": "2024/01/02", "date_left": "2025/03/04"}],
              "benched": [], "transactions": [{"date": "x"}]}]}
            """,
        ).segments.single()
        assertEquals("vora", roster.active.first().alias)
        assertEquals("2025/03/04", roster.former.first().dateLeft)
        assertEquals(
            listOf("Players" to "vora", "Substitutes" to "spare", "Staff" to "boss", "Former" to "old"),
            RosterGroup.of(roster).map { it.title to it.members.single().alias },
        )

        val transaction = decode<V2ProfileCollection<V2TeamTransaction>>(
            """
            {"status": 200, "segments": [{"date": "2025/11/07", "action": "join",
              "player": {"name": "bang", "id": "3880", "url": "", "avatar": "", "country": "us"}, "role": "Player"}]}
            """,
        ).segments.single()
        assertEquals("3880", transaction.player?.id)
        assertEquals("Joined", TeamTransfer(transaction).title)
    }

    @Test
    fun upcomingKeepsYesterdayOnwardSoonestFirst() {
        val items = TeamFixtureSchedule.upcoming(
            listOf(
                fixture("1", "2026/11/16"),
                fixture("2", "2026/11/24"),
                fixture("3", "2026/11/23"),
                fixture("4", null),
                fixture("5", "2026/11/22"),
                fixture("3", "2026/11/23"),
            ),
            now = date(2026, 11, 23, zone, hour = 23),
            zone = zone,
        )
        assertEquals(listOf("5", "3", "2", "4"), items.map { it.fixture.matchId })
    }

    @Test
    fun scheduleHidesCompletedAndHydratesRecentRows() {
        val now = date(2026, 11, 23, zone, hour = 12)
        val items = TeamFixtureSchedule.upcoming(
            listOf(
                fixture("y", "2026/11/22"),
                fixture("t", "2026/11/23"),
                fixture("a", "2026/11/25"),
                fixture("b", "2026/11/26"),
                fixture("c", "2026/11/27"),
            ),
            now,
            zone,
        )
        val details = mapOf("y" to detail("completed"), "t" to detail("live"))
        val visible = TeamFixtureSchedule.hidingCompleted(items, details)
        assertEquals(listOf("t", "a", "b", "c"), visible.map { it.fixture.matchId })

        val hydrated = items.withIndex().filter { TeamFixtureSchedule.shouldHydrate(it.value, it.index, now, zone) }
        assertEquals(listOf("y", "t", "a"), hydrated.map { it.value.fixture.matchId })

        // Past the row limit, rows dated today or earlier are still checked.
        val late = TeamFixtureSchedule.Item(fixture("late", "2026/11/23"), LocalDate.of(2026, 11, 23))
        assertTrue(TeamFixtureSchedule.shouldHydrate(late, 7, now, zone))
        assertFalse(TeamFixtureSchedule.shouldHydrate(items[4], 7, now, zone))
    }

    @Test
    fun scheduleDaysLeaveOutTheMatchOnTheCard() {
        val items = listOf(fixture("1", "2026/11/23"), fixture("2", "2026/11/23"), fixture("3", "2026/11/24"), fixture("x", null))
            .map { TeamFixtureSchedule.Item(it, parseApiDay(it.date)) }
        // The page printed the 24th, but it starts late on the 23rd here.
        val details = mapOf("3" to detail("scheduled", startsAt = "2026-11-23T22:30:00Z"))
        fun days(unavailable: Set<String> = emptySet()) =
            TeamFixtureSchedule.days(items, details, unavailable, zone).map { day -> day.date?.dayOfMonth to day.items.map { it.index } }
        assertEquals(listOf(23 to listOf(1, 2), null to listOf(3)), days())
        assertEquals("Without its detail there is no card", listOf(23 to listOf(0, 1, 2), null to listOf(3)), days(setOf("1")))
    }

    @Test
    fun fixturesAreToldFromTheSideOfThePage() {
        val fixture = fixture("1", null)
        assertEquals("B", TeamFixtureFacts.of(fixture, "A", null).opponentName)
        assertEquals("A", TeamFixtureFacts.of(fixture, "b", null).opponentName)
        assertEquals("B", TeamFixtureFacts.of(fixture, "Renamed", null).opponentName)
    }

    @Test
    fun mapPercentPrefersCountsOverText() {
        assertEquals(0.75, TeamMapPercent.rate(3, 1, "10%"))
        assertEquals(0.64, TeamMapPercent.rate(0, 0, "64%"))
        assertNull(TeamMapPercent.rate(0, 0, "-"))
    }

    @Test
    fun mapStatsRangeDateStart() {
        val now = date(2026, 11, 23, zone, hour = 12)
        assertNull(TeamMapStatsRange.AllTime.dateStart(now, zone))
        assertEquals("2025-11-23", TeamMapStatsRange.PastYear.dateStart(now, zone))
        assertEquals("2026-08-25", TeamMapStatsRange.Past90Days.dateStart(now, zone))
    }

    @Test
    fun countdowns() {
        val now = date(2026, 11, 23)
        assertEquals("in 2d 5h", countdownText(now.plusSeconds(53 * 3600), now))
        assertEquals("in 1h 20m", countdownText(now.plusSeconds(80 * 60), now))
        assertEquals("in 1m", countdownText(now.plusSeconds(20), now))
        assertEquals("Starting", countdownText(now, now))
    }

    @Test
    fun finishedMatchesPreferTheTidierListing() {
        val match = decode<V2ProfileMatch>(
            """
            {"match_id": "1", "event": "Cup 2026UBF", "date": "2026/12/219:30 am", "score": "2:0", "result": "win",
             "team1": {"name": "A"}, "team2": {"name": "B"},
             "match": {"event": {"name": "Cup 2026", "stage": "UBF", "series": ""}}}
            """,
        )
        assertEquals("Cup 2026 · UBF", match.eventLine)
        assertEquals(LocalDate.of(2026, 12, 21), match.day)
        assertEquals(MatchOutcome.Won, match.outcome)
        assertEquals("Won 2–0", match.resultText)

        val broken = decode<V2ProfileMatch>(
            """{"match_id": "1", "event": "Cup", "team1": {"name": "A"}, "team2": {"name": "B"}, "match": {"teams": 7}}""",
        )
        assertNull("An unreadable listing must not cost the row", broken.listing)
        assertEquals("Cup", broken.eventLine)
        assertEquals("–", broken.resultText)
    }

    @Test
    fun placementsAreReadFromTheSeriesWhenTheyAreOnlyThere() {
        val placement = V2EventPlacement(event = "Cup", series = "Main Event – 1st", placement = "")
        assertEquals("1st", placement.shortPlacement)
        assertEquals("Main Event", placement.stage)
        assertEquals("Swiss", V2EventPlacement(event = "Cup", series = "Swiss", placement = "3rd").stage)
    }

    @Test
    fun sectionLandsAfterLeavingItMidRequest() = runBlocking {
        val release = CountDownLatch(1)
        var isFailing = false
        TestServer { request ->
            if ("schedule" in request.target) release.await(5, TimeUnit.SECONDS)
            if (isFailing) response(code = 503) else response("""{"status": "success", "data": {"segments": []}}""")
        }.use { server ->
            val clock = TestClock(date(2026, 11, 23, zone, hour = 12), zone)
            val store = TeamSectionsStore(1, server.client, this, clock)
            val visit = launch { store.load(TeamProfileSection.Schedule) }
            withTimeout(5_000) { while (server.targets.isEmpty()) delay(5) }
            assertEquals(TeamSectionState.Loading, store.state.value.schedule)
            visit.cancelAndJoin()
            release.countDown()
            withTimeout(5_000) { store.state.first { it.schedule.isLoaded } }

            store.setMapStatsRange(TeamMapStatsRange.PastYear)
            store.load(TeamProfileSection.Maps)
            assertEquals("/v2/team/1/stats?date_start=2025-11-23", server.targets.last())
            assertTrue(store.state.value.shownMapStats.isLoaded)

            isFailing = true
            store.refresh(TeamProfileSection.Maps)
            assertTrue("Content stays, with a notice", store.state.value.shownMapStats.isLoaded)
            assertEquals(false, store.state.value.refreshFailure(TeamProfileSection.Maps)?.isOffline)
            assertNull(store.state.value.refreshFailure(TeamProfileSection.Schedule))
            store.load(TeamProfileSection.Roster)
            assertTrue(store.state.value.roster is TeamSectionState.Failed)
        }
    }

    @Test
    fun scheduleReadsStartTimesFromTheMatchPages() = runBlocking {
        val store = TeamScheduleStore(
            MatchDetailRepository { id, light ->
                assertTrue(light)
                if (id == 1) ApiAnswer(detail("live")) else error("No such match")
            },
        )
        store.hydrate(fixture("1", null))
        store.hydrate(fixture("2", null))
        store.hydrate(fixture("none", null))
        assertEquals(setOf("1"), store.state.value.details.keys)
        assertEquals(setOf("2"), store.state.value.unavailable)
    }

    private fun detail(status: String, startsAt: String? = null): V3MatchDetail = decode(
        """
        {"id": 1, "url": "", "status": "$status", "starts_at": ${startsAt?.let { "\"$it\"" }}, "event": {"name": "Cup"}}
        """,
    )
}
