package com.chefski.flank.data

import com.chefski.flank.data.facts.EventBracketBlock
import com.chefski.flank.data.facts.EventStandings
import com.chefski.flank.data.facts.EventStatSort
import com.chefski.flank.data.facts.FlankDates
import com.chefski.flank.data.facts.MatchBoard
import com.chefski.flank.data.facts.MatchFacts
import com.chefski.flank.data.facts.eventRegionFlag
import com.chefski.flank.data.facts.emptyEventsState
import com.chefski.flank.data.facts.eventsIn
import com.chefski.flank.data.facts.hasStartTime
import com.chefski.flank.data.facts.scheduledAt
import com.chefski.flank.data.model.EventsSegment
import com.chefski.flank.data.model.V3EconomyRow
import com.chefski.flank.data.model.V3EntityMeta
import com.chefski.flank.data.model.V3EventDetail
import com.chefski.flank.data.model.V3EventGroup
import com.chefski.flank.data.model.V3EventGroupTeam
import com.chefski.flank.data.model.V3EventGroupTeam.Record
import com.chefski.flank.data.model.V3EventGroupTeamState
import com.chefski.flank.data.model.V3EventListQuery
import com.chefski.flank.data.model.V3EventRef
import com.chefski.flank.data.model.V3EventStatsData
import com.chefski.flank.data.model.V3EventStatus
import com.chefski.flank.data.model.V3EventSummary
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.model.V3PageMeta
import com.chefski.flank.data.model.V3Response
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.data.store.EventDetailStore
import com.chefski.flank.data.store.EventListState
import com.chefski.flank.data.store.EventListStore
import com.chefski.flank.data.store.ListCache
import com.chefski.flank.data.store.ListLoadState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EventsApiTest {
    @Test
    fun ongoingWaitsForBothFeedsBeforeShowingAnEmptyState() {
        val empty = ListLoadState.Empty
        val loading = ListLoadState.Loading
        val failure = ListLoadState.Failed("offline", true)
        assertEquals(loading, emptyEventsState(EventsSegment.Ongoing, empty, loading))
        assertEquals(loading, emptyEventsState(EventsSegment.Ongoing, loading, empty))
        assertEquals(failure, emptyEventsState(EventsSegment.Ongoing, empty, failure))
        assertEquals(failure, emptyEventsState(EventsSegment.Ongoing, failure, empty))
        assertEquals(empty, emptyEventsState(EventsSegment.Ongoing, empty, empty))
        assertEquals(empty, emptyEventsState(EventsSegment.Upcoming, empty, loading))
        assertEquals(empty, emptyEventsState(EventsSegment.Completed, empty, failure))
    }

    @get:Rule
    val folder = TemporaryFolder()

    private val zone = ZoneId.of("Europe/Warsaw")
    private val locale = Locale.UK

    @Test
    fun anEventMatchWithoutAPrintedTimeOnlyHasADay() {
        for (time in listOf("null", "\"TBD\"")) {
            val match = eventMatch(time)
            val day = match.scheduledAt(zone)!!

            assertEquals(LocalDate.of(2026, 12, 21), day.atZone(zone).toLocalDate())
            assertFalse(match.hasStartTime(zone))

            val facts = MatchFacts(match, zone)
            val clock = FlankDates.time(day, zone, locale, is24Hour = true)
            val soon = day.minusSeconds(20 * 60)
            assertNull(facts.minutesToStart(soon))
            assertEquals("Today", facts.statusLine(soon, zone, locale, is24Hour = true))
            assertFalse(clock in facts.accessibilityLabel(soon, zone, locale, is24Hour = true))
        }
    }

    @Test
    fun anEventMatchPrefersItsPrintedTimeToItsTimestamp() {
        val match = eventMatch("\"11:30 AM\"")
        assertEquals(Instant.parse("2026-12-21T16:30:00Z"), match.scheduledAt(zone))
        assertTrue(match.hasStartTime(zone))
        assertEquals("Results print it in lower case", match.scheduledAt(zone), eventMatch("\"11:30 am\"").scheduledAt(zone))
    }

    @Test
    fun scoresAreSpokenBeforeTheResultIsKnown() {
        fun label(first: Int?, second: Int?) = MatchFacts(
            matchId = 1,
            status = V3MatchStatus.Unknown,
            startsAt = null,
            teams = listOf(V3TeamRef(name = "Alpha", score = first), V3TeamRef(name = "Beta", score = second)),
            event = V3EventRef(name = ""),
        ).accessibilityLabel(Instant.EPOCH, zone, locale, is24Hour = true)

        assertTrue("score 1 to 0" in label(1, 0))
        assertTrue("Beta score 2" in label(null, 2))
        assertFalse("score" in label(null, null))
    }

    @Test
    fun oneTeamsEconomyIsNotShownForBoth() {
        val board = MatchBoard(
            decode<V3MatchDetail>(
                """
                {"id": 1, "url": "", "status": "completed", "event": {"name": "Event"},
                 "teams": [{"id": 1, "name": "Alpha"}, {"id": 2, "name": "Beta"}]}
                """,
            ),
        )
        val beta = V3EconomyRow(teamId = 2, pistolWins = 1)
        val unnamed = listOf(V3EconomyRow(pistolWins = 0), V3EconomyRow(pistolWins = 2))

        assertNull(board.economyRow(0, listOf(beta)))
        assertEquals(beta, board.economyRow(1, listOf(beta)))
        assertEquals(0, board.economyRow(0, unnamed)?.pistolWins)
        assertEquals(2, board.economyRow(1, unnamed)?.pistolWins)
    }

    @Test
    fun aStageOfEmptyShellsHasNoContent() {
        val detail = decode<V3EventDetail>(
            """
            {"id": 1, "name": "Event", "url": "", "status": "ongoing", "prize": {},
             "groups": [{"name": "Group A", "teams": []}],
             "brackets": [{"type": "upper", "rounds": [{"name": "Final", "matches": []}]}]}
            """,
        )
        assertFalse(detail.hasStageContent)
        assertTrue(EventStandings.tables(detail).isEmpty())
        assertTrue(EventBracketBlock.blocks(detail.brackets).isEmpty())
    }

    @Test
    fun switchingBackToASegmentKeepsItsLoadedPages() = runBlocking {
        TestServer { request ->
            val page = request.url.queryParameter("page")
            response(
                """
                {"api_version": "3", "data": [{"id": ${page}00, "name": "Event $page", "status": "completed",
                  "url": "/event/${page}00"}], "meta": {"page": $page}}
                """,
            )
        }.use { server ->
            val store = EventListStore(V3EventListQuery.Completed, server.client, ListCache(folder.root))
            fun ids() = store.state.value.events.map { it.id }

            store.fetchIfNeeded()
            store.loadMore()
            assertEquals(listOf(100, 200), ids())

            // Coming back to the segment doesn't throw page 2 away or ask again.
            store.fetchIfNeeded()
            assertEquals(listOf(100, 200), ids())
            assertEquals(2, server.targets.size)

            // Pull to refresh still reloads.
            store.fetch()
            assertEquals(3, server.targets.size)
            assertEquals(listOf(100), ids())
            assertFalse(store.state.value.isRefreshing)
        }
    }

    @Test
    fun eventListDecodesSparseLiveEvent() {
        val body = decode<V3Response<List<V3EventSummary>, V3PageMeta>>(fixture("event-list"))

        assertEquals(1, body.meta.page)
        assertEquals(2, body.data.size)
        assertEquals(V3EventStatus.Unknown, body.data[0].status)
        assertNull(body.data[0].dateText)
        assertNull(body.data[0].prize.displayText)
        assertEquals(V3EventStatus.Ongoing, body.data[1].status)
        assertNull("TBD prize pools are hidden", body.data[1].prize.displayText)
        assertEquals("https://owcdn.net/img/dark.png", body.data[1].image.preferred(isDark = true))
    }

    @Test
    fun eventDetailDecodesStagesPrizesAndBrackets() {
        val detail = decode<V3Response<V3EventDetail, V3EntityMeta>>(fixture("event-detail")).data

        assertEquals(2283, detail.id)
        assertEquals("$2,250,000", detail.prize.displayText)
        assertEquals(listOf("playoffs", "group-stage"), detail.stages.map { it.slug })
        assertEquals("playoffs", detail.activeStage?.slug)
        assertEquals(624, detail.teams.first().team.id)
        assertEquals("Jinggg", detail.teams.first().players.first().name)
        assertEquals("NRG", detail.prizes.first().team?.name)
        assertEquals(V3EventGroupTeamState.Advanced, detail.groups.first().teams.first().state)
        assertEquals(2, detail.brackets.first().rounds.first().matches.first().teams.first().score)
        assertTrue(detail.hasStageContent)

        val table = EventStandings.tables(detail).single()
        assertEquals("Group A", table.title)
        assertEquals("2–0", table.rows.single().value)
        assertEquals(
            listOf("Status", "Matches", "Maps", "Rounds", "Round difference"),
            table.rows.single().facts.map { it.label },
        )
    }

    @Test
    fun eventStatsDecodesPlayers() {
        val body = decode<V3Response<V3EventStatsData, V3EntityMeta>>(fixture("event-stats"))
        val player = body.data.players.single()

        assertEquals(2283, body.meta.id)
        assertEquals("aspas", player.player.name)
        assertEquals(1.33, player.rating)
        assertNull(player.headshotPercent)
        assertEquals("164.7", EventStatSort.AverageDamagePerRound.formatted(player, locale))
        assertEquals("79%", EventStatSort.Kast.formatted(player, locale))
    }

    @Test
    fun groupStandingReadsCurrentAndShiftedApiRows() {
        fun row(seriesWins: Int, seriesLosses: Int, mapsWon: Int, mapsLost: Int, roundsWon: Int? = null, roundsLost: Int? = null) =
            V3EventGroupTeam(
                rank = 1,
                team = V3TeamRef(id = 1, name = "Alpha"),
                state = V3EventGroupTeamState.Advanced,
                seriesWins = seriesWins,
                seriesLosses = seriesLosses,
                mapsWon = mapsWon,
                mapsLost = mapsLost,
                roundsWon = roundsWon,
                roundsLost = roundsLost,
            )

        val current = row(3, 0, 6, 1, 90, 49).standing
        assertEquals(Record(3, 0), current.series)
        assertEquals(Record(6, 1), current.maps)
        assertEquals("derived from rounds when the API leaves it out", 41, current.roundDifferential)

        // API builds before the group-table fix: every column one place to the left.
        val shifted = row(6, 1, 90, 49, 41).standing
        assertNull(shifted.series)
        assertEquals(Record(6, 1), shifted.maps)
        assertEquals(41, shifted.roundDifferential)

        // Shifted, and the differential cell was blank, so nothing landed in rounds_won: 139
        // "maps" from 7 series is impossible, so it's still read as shifted.
        val shiftedBlank = row(6, 1, 90, 49)
        assertTrue(shiftedBlank.isShiftedLegacyRow)
        assertNull(shiftedBlank.standing.series)
        assertEquals(Record(6, 1), shiftedBlank.standing.maps)
        assertEquals(41, shiftedBlank.standing.roundDifferential)

        // A current row whose rounds cell was blank is not mistaken for a shifted one.
        val noRounds = row(3, 0, 6, 1)
        assertFalse(noRounds.isShiftedLegacyRow)
        assertEquals(Record(3, 0), noRounds.standing.series)
    }

    @Test
    fun unnamedGroupsHaveNoDisplayName() {
        for (name in listOf("Unknown", "Standings", " ")) assertNull(V3EventGroup(name = name).displayName)
        assertEquals("Group A", decode<V3EventGroup>("""{"name": "Group A"}""").displayName)
    }

    @Test
    fun internationalRegionHasNoFlag() {
        assertNull(eventRegionFlag("un"))
        assertEquals("🇰🇷", eventRegionFlag("kr"))
    }

    @Test
    fun bracketsOpenOnTheRoundTheEventHasGotTo() {
        fun match(id: Int, day: Int?, winner: Boolean = false) = """
            {"id": $id, "url": "", "starts_at": ${day?.let { "\"2026-12-${it}T10:00:00Z\"" }},
             "teams": [{"name": "A", "is_winner": $winner}, {"name": "B"}]}
        """
        val detail = decode<V3EventDetail>(
            """
            {"id": 1, "name": "Event", "url": "", "brackets": [
              {"type": "upper", "rounds": [{"name": "Round 1", "matches": [${match(1, 10, winner = true)}]},
                                           {"name": "Grand Final", "matches": [${match(4, null)}]}]},
              {"type": "lower", "rounds": [{"name": "Round 1", "matches": [${match(2, 12)}]},
                                           {"name": "Lower Final", "matches": [${match(3, 11)}]}]}]}
            """,
        )
        val block = EventBracketBlock.blocks(detail.brackets).single()
        assertEquals(listOf("Upper: Round 1", "Lower: Round 1", "Lower Final", "Grand Final"), block.roundTitles)
        assertEquals(2, block.currentRound)
        assertEquals("Bracket", block.title)
    }

    @Test
    fun liveEventsLeadTheOngoingOnesAndNeverHideWhenOffline() {
        fun event(id: Int, status: V3EventStatus) = V3EventSummary(id = id, name = "$id", status = status, url = "")
        val list = EventListState(
            events = listOf(event(1, V3EventStatus.Ongoing), event(2, V3EventStatus.Upcoming), event(3, V3EventStatus.Ongoing)),
            hasLoaded = true,
        )
        val live = EventListState(events = listOf(event(3, V3EventStatus.Ongoing), event(9, V3EventStatus.Unknown)))
        fun ids(segment: EventsSegment, list: EventListState) = eventsIn(segment, list, live).map { it.id }

        assertEquals(listOf(3, 9, 1), ids(EventsSegment.Ongoing, list))
        assertEquals(listOf(2), ids(EventsSegment.Upcoming, list))
        val loading = EventListState(loadState = ListLoadState.Loading)
        assertTrue("The upcoming list may still name it", ids(EventsSegment.Ongoing, loading).isEmpty())
        val failed = EventListState(loadState = ListLoadState.Failed("", retryable = true))
        assertEquals(listOf(3, 9), ids(EventsSegment.Ongoing, failed))
    }

    @Test
    fun eventPageLoadsSectionsOnceAndFallsBackOnSavedOnes() = runBlocking {
        var isFailing = false
        TestServer { request ->
            when {
                isFailing -> response(code = 502)
                "/matches" in request.target -> response("""{"api_version": "3", "data": [], "meta": {"event_id": 2283}}""")
                "/stats" in request.target -> response(fixture("event-stats"))
                else -> response(fixture("event-detail"))
            }
        }.use { server ->
            val store = EventDetailStore(2283, server.client, ListCache(folder.root))
            store.fetchDetail()
            store.fetchMatches()
            store.fetchMatches()
            store.fetchStats()
            store.fetchStage("playoffs")
            assertEquals("Empty counts as loaded, and the default stage came with the page", 3, server.targets.size)
            assertEquals(ListLoadState.Empty, store.state.value.matchesState)
            store.fetchStage("group-stage")
            assertEquals("/v3/events/2283?stage=group-stage", server.targets.last())
            assertEquals(ListLoadState.Loaded, store.state.value.stageStates["group-stage"])

            isFailing = true
            val relaunched = EventDetailStore(2283, server.client, ListCache(folder.root))
            relaunched.fetchDetail()
            relaunched.fetchStats()
            assertEquals("Valorant Champions 2025", relaunched.state.value.detail?.name)
            assertTrue(relaunched.state.value.detailState.isShowingSaved)
            assertEquals(1, relaunched.state.value.stats.size)
            assertTrue(relaunched.state.value.statsState.isShowingSaved)
            relaunched.fetchStage("group-stage")
            assertTrue(relaunched.state.value.stageStates.getValue("group-stage").isFailed)
        }
    }

    private fun eventMatch(time: String): V3Match = decode(
        """
        {"id": 1, "source": "event", "url": "", "status": "scheduled", "starts_at": "2027-02-03T10:00:00Z",
         "display": {"date": "Mon, December 21, 2026", "time": $time}, "event": {"name": "Event"},
         "teams": [{"name": "Alpha"}, {"name": "Beta"}]}
        """,
    )
}
