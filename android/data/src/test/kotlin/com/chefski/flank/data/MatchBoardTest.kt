package com.chefski.flank.data

import com.chefski.flank.data.api.ApiAnswer
import com.chefski.flank.data.facts.BuyKind
import com.chefski.flank.data.facts.HomeLead
import com.chefski.flank.data.facts.MapVetoStep
import com.chefski.flank.data.facts.MapVetoStep.Action
import com.chefski.flank.data.facts.MatchBoard
import com.chefski.flank.data.facts.MatchBoard.MapState
import com.chefski.flank.data.facts.MatchBoard.Section
import com.chefski.flank.data.facts.MatchFilter
import com.chefski.flank.data.facts.MatchMeeting
import com.chefski.flank.data.facts.PlayerLine
import com.chefski.flank.data.facts.RoundWinMethod
import com.chefski.flank.data.facts.StreamProvider
import com.chefski.flank.data.model.FavoriteTeam
import com.chefski.flank.data.model.HomeMatchList
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.ListPaging
import com.chefski.flank.data.store.MatchDetailRepository
import com.chefski.flank.data.store.MatchListState
import com.chefski.flank.data.store.TeamLogoLookup
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchBoardTest {
    private val now = Instant.parse("2026-12-23T12:00:00Z")

    // Maps

    @Test
    fun vetoLineIsReadStepByStep() {
        assertEquals(
            listOf(
                MapVetoStep(Action.Ban, "JL", "Bind"),
                MapVetoStep(Action.Pick, "MIR Gaming", "Ice Box"),
                MapVetoStep(Action.Remains, null, "Lotus"),
            ),
            MapVetoStep.parse("JL ban Bind; MIR Gaming pick Ice Box; ; Lotus remains"),
        )
        assertNull("The raw text shows instead", MapVetoStep.parse("JL ban Bind; coin toss"))
        assertNull(MapVetoStep.parse(" "))
    }

    @Test
    fun mapsSayWhatIsOnAndWhoWon() {
        val games = """
            {"id": 1, "number": 1, "map_name": "Lotus", "status": "completed", "score": {"team1": 13, "team2": 9}},
            {"id": 2, "number": 2, "map_name": "Haven", "status": "unknown", "score": {"team1": 1, "team2": 0}},
            {"id": 3, "number": 3, "map_name": "TBD", "status": "scheduled"}
        """
        val live = board("live", games)
        assertEquals("A map with a score is on, even if the API didn't mark it", 2, live.liveGameId)
        assertEquals(listOf(MapState.Played, MapState.Live, MapState.Unplayed), live.detail.games.map(live::state))
        assertEquals(listOf(1, 2), live.listedGames.map { it.id })
        assertEquals(0, live.winner(live.detail.games[0]))
        assertNull(live.winner(live.detail.games[1]))
        assertTrue(live.isInProgress(live.detail.games[1]))

        val between = board("live", games.replace("\"team1\": 1,", "\"team1\": 0,"))
        assertEquals(listOf(MapState.Played, MapState.UpNext, MapState.Unplayed), between.detail.games.map(between::state))
    }

    @Test
    fun aDeciderNeedsEvidence() {
        fun decider(format: String, veto: String?, games: Int = 3): List<Int> {
            val maps = (1..games).joinToString(",") {
                """{"id": $it, "number": $it, "map_name": "${listOf("Lotus", "Haven", "Bind")[it - 1]}", "status": "scheduled"}"""
            }
            val board = board("scheduled", maps, format, veto)
            return board.detail.games.filter(board::isDecider).map { it.id }
        }
        assertEquals(listOf(2), decider("Bo3", "A pick Lotus; B pick Bind; Haven remains"))
        assertEquals(listOf(3), decider("Bo3", null))
        assertEquals("A partial list ending early is not enough", emptyList<Int>(), decider("Bo3", null, games = 2))
        assertEquals("A Bo2 can end 1–1", emptyList<Int>(), decider("Bo2", null, games = 2))
    }

    @Test
    fun tagsComeFromThePlayersWhenTheTeamHasNone() {
        val board = board(
            "completed",
            """
            {"id": 1, "number": 1, "status": "completed", "players": {
              "team1": [{"player": {"name": "a"}, "team_tag": "JL"}], "team2": []}}
            """,
        )
        assertEquals("JL", board.shortName(0))
        assertEquals("MIR Gaming", board.shortName(1))
        assertEquals(0, board.position("jl"))
        assertEquals(1, board.position("MIR"))
        assertNull(board.position("SEN"))
        assertEquals(listOf(Section.Overview, Section.Players), board.sections)
    }

    @Test
    fun roundEndingsHaveOneNameEach() {
        assertEquals("Spike defused", RoundWinMethod.of("defuse")?.title)
        assertEquals(RoundWinMethod.of("Spike defused"), RoundWinMethod.of("defuse"))
        assertEquals("Time ran out", RoundWinMethod.of("Time expired")?.title)
        assertEquals("Surrender vote", RoundWinMethod.of("surrender_vote")?.title)
        assertNull(RoundWinMethod.of(" "))
    }

    // Players

    @Test
    fun playersNumbersAddUpOverMapsByTheirRounds() {
        fun game(id: Int, score: Pair<Int, Int>, rating: Double, agent: String, kills: Int) = """
            {"id": $id, "number": $id, "status": "completed", "score": {"team1": ${score.first}, "team2": ${score.second}},
             "players": {"team1": [{"player": {"id": 1, "name": "ace"}, "rating": $rating, "kills": $kills, "agent": "$agent",
                                    "headshot_percent": 30}],
                         "team2": [{"player": {"id": 2, "name": "foe"}, "rating": 0.9, "kills": 1},
                                   {"player": {"id": 3, "name": "top"}, "rating": 1.4, "kills": 5}]},
             "performance": {"kill_matrix": [{"player": {"id": 1, "name": "ace"},
                                              "matchups": [{"opponent": {"id": 2, "name": "foe"}, "kills": 3, "deaths": 1, "differential": 2}]}],
                             "advanced_stats": [{"player": {"id": 1, "name": "ace"}, "multi_kills": {"two": 1}, "economy_rating": 60}]}}
        """
        val board = board(
            "completed",
            listOf(game(1, 13 to 7, 1.5, "Jett", 20), game(2, 5 to 5, 0.9, "Omen", 6), game(3, 5 to 5, 0.9, "Omen", 4)).joinToString(","),
        )

        val (team, others) = PlayerLine.teams(null, board)
        val ace = team.single()
        assertEquals("(1.5 × 20 + 0.9 × 10 + 0.9 × 10) ÷ 40", "1.20", ace.ratingText(Locale.UK))
        assertEquals("30 / – / –", ace.killsDeathsAssists)
        assertEquals("Most played first", listOf("Omen", "Jett"), ace.agents)
        assertNull("Can't be averaged over maps", ace.headshotPercent)
        assertEquals("3 × 2K", ace.multiKillsText)
        assertEquals("None", ace.clutchesText)
        assertNull(ace.advanced?.economyRating)
        assertEquals("Best first", listOf("top", "foe"), others.map { it.player.name })
        val duel = others[1].duels.single()
        assertEquals("The same duels turned around", listOf(3, 9, -6), listOf(duel.kills, duel.deaths, duel.differential))

        val oneMap = PlayerLine.teams(board.detail.games[0], board)[0].single()
        assertEquals(30.0, oneMap.headshotPercent)
        assertEquals("−3", PlayerLine.signed(-3))
    }

    @Test
    fun economyAddsUpTheMapsRatherThanTrustingTheTotals() {
        fun game(id: Int, wins: Int) = """
            {"id": $id, "number": $id, "status": "completed", "economy": [
              {"team_id": 1, "pistol_wins": 1, "full": {"rounds": 10, "wins": $wins}},
              {"team_id": 2, "pistol_wins": 1, "full": {"rounds": 10, "wins": 2}}]}
        """
        val board = board("completed", game(1, 4) + "," + game(2, 5))
        val all = BuyKind.of(board, gameId = null)
        assertEquals(listOf("Pistol rounds", "Full buys"), all.map { it.title })
        assertEquals(listOf("2 of 4", "2 of 4"), all[0].sides.map { it.text })
        assertEquals(listOf("9 of 20", "4 of 20"), all[1].sides.map { it.text })
        assertEquals("5 of 10", BuyKind.of(board, gameId = 2)[1].sides[0].text)
    }

    // History

    @Test
    fun earlierMeetingsAreToldInThisMatchsOrder() {
        fun meeting(one: String, two: String, second: String = "MIR Gaming"): MatchMeeting {
            val detail = decode<V3MatchDetail>(
                """
                {"id": 7, "url": "", "status": "scheduled", "event": {"name": "Cup"},
                 "teams": [{"id": 1, "name": "Jadeite"}, {"name": "$second"}],
                 "head_to_head": [{"id": 1, "url": "", "teams": [$one, $two], "score": {"team1": 2, "team2": 1}}]}
                """,
            )
            return MatchMeeting.of(MatchBoard(detail)).single()
        }
        assertEquals(0, meeting("""{"id": 1, "name": "Old name"}""", """{"name": "mir gaming"}""").winner)
        assertEquals(1, meeting("""{"name": "MIR Gaming"}""", """{"name": "Jadeite"}""").winner)
        assertEquals("One known side settles it", 1, meeting("""{"name": "Renamed"}""", """{"id": 1, "name": "J"}""").winner)
        assertNull("Nobody knows which one is TBD", meeting("""{"name": "Other"}""", """{"id": 1, "name": "J"}""", second = "TBD").score)
    }

    @Test
    fun streamsAreGroupedBySite() {
        assertEquals(StreamProvider.YouTube, StreamProvider.of(" YT "))
        assertEquals(StreamProvider.Twitch, StreamProvider.of("twitch.tv"))
        assertEquals(StreamProvider.Other, StreamProvider.of(null))
    }

    // Home

    private val sentinels = FavoriteTeam(2, "Sentinels", null)

    private fun lead(
        live: List<V3Match> = emptyList(),
        upcoming: List<V3Match> = emptyList(),
        liveState: ListLoadState = ListLoadState.Empty,
        upcomingState: ListLoadState = ListLoadState.Loaded,
        favorites: List<FavoriteTeam> = emptyList(),
        filtersFavorites: Boolean = false,
    ): HomeLead {
        fun state(matches: List<V3Match>, loadState: ListLoadState) = MatchListState(matches, loadState, ListPaging(1))
        return HomeLead.of(
            state(live, liveState), state(upcoming, upcomingState), state(emptyList(), ListLoadState.Idle),
            HomeMatchList.Upcoming, favorites, filtersFavorites, now,
        )
    }

    @Test
    fun theLeadIsLiveOrTheMatchToLookForwardTo() {
        val soon = match(1, 8, "2026-12-23T13:00:00Z")
        val favorite = match(2, 2, "2026-12-24T13:00:00Z")
        val late = match(3, 9, "2026-12-23T11:50:00Z")
        val gone = match(4, 9, "2026-12-23T11:40:00Z")

        assertEquals(HomeLead.Content.Live(listOf(soon)), lead(live = listOf(soon), upcoming = listOf(late)).content)
        assertEquals("It should have begun; the live list picks it up soon", HomeLead.Content.Next(late), lead(upcoming = listOf(gone, late, soon)).content)
        assertEquals(HomeLead.Content.Next(favorite), lead(upcoming = listOf(soon, favorite), favorites = listOf(sentinels)).content)
        assertTrue(lead(upcoming = listOf(soon), favorites = listOf(sentinels), filtersFavorites = true).isEmpty)
        assertEquals(HomeLead.Content.Loading, lead(liveState = ListLoadState.Loading, upcomingState = ListLoadState.Empty).content)
    }

    @Test
    fun aFailureIsOnlySaidOnce() {
        val failed = ListLoadState.Failed("Offline", retryable = true)
        assertEquals("Offline", lead(liveState = failed).unavailableMessage)
        assertNull("The list below says the same", lead(liveState = failed, upcomingState = failed).unavailableMessage)
        assertEquals("live, unavailable", HomeLead(HomeLead.Content.Live(listOf(match(1, 2, null))), "x").stage)
    }

    @Test
    fun matchesAreFilteredByFavouriteAndText() {
        val matches = listOf(match(1, 2, null), match(2, 8, null))
        fun ids(filter: MatchFilter) = filter.apply(matches).map { it.id }
        assertEquals(listOf(1, 2), ids(MatchFilter()))
        assertEquals(listOf(1), ids(MatchFilter.of(favoritesOnly = true, listOf(sentinels), "")))
        assertFalse("Nothing to filter by", MatchFilter.of(favoritesOnly = true, emptyList(), "").isActive)
        assertEquals(listOf(2), ids(MatchFilter(searchText = "team 8")))
        assertEquals(listOf(1, 2), ids(MatchFilter(searchText = "CHAMPIONS")))
        assertEquals(emptyList<Int>(), ids(MatchFilter(listOf(sentinels), "team 8")))
    }

    // Logos

    @Test
    fun missingLogosComeFromTheMatchPage() = runBlocking {
        val detail = decode<V3MatchDetail>(
            """
            {"id": 7, "url": "", "status": "scheduled", "event": {"name": "Cup"}, "teams": [
              {"id": 1, "name": "Alpha", "image": {"url": "a.png"}}, {"id": 2, "name": "Beta", "image": {"url": "b.png"}}]}
            """,
        )
        var requests = 0
        val repository = MatchDetailRepository { _, _ ->
            requests += 1
            ApiAnswer(detail)
        }
        suspend fun logo(team: V3TeamRef?, position: Int, matchId: Int? = 7) =
            TeamLogoLookup(team, matchId, position).fetch(repository)?.url
        assertEquals("b.png", logo(V3TeamRef(name = "BETA"), position = 0))
        assertEquals("Its place decides when the name is another", "a.png", logo(V3TeamRef(name = "Renamed"), position = 0))
        assertNull(logo(V3TeamRef(name = "TBD"), position = 0, matchId = 8))
        assertNull(logo(V3TeamRef(name = "Alpha"), position = 0, matchId = null))
        assertEquals(1, requests)
    }

    private fun match(id: Int, team: Int, startsAt: String?): V3Match = decode(
        """
        {"id": $id, "source": "upcoming", "url": "", "status": "scheduled",
         "starts_at": ${startsAt?.let { "\"$it\"" }}, "event": {"name": "Champions"},
         "teams": [{"id": $team, "name": "Team $team"}, {"id": 99, "name": "Other"}]}
        """,
    )

    private fun board(status: String, games: String, format: String = "Bo3", veto: String? = null) = MatchBoard(
        decode(
            """
            {"id": 7, "url": "", "status": "$status", "format": "$format", "map_vetos": ${veto?.let { "\"$it\"" }},
             "event": {"name": "Cup"}, "teams": [{"id": 1, "name": "Jadeite"}, {"id": 2, "name": "MIR Gaming"}],
             "games": [$games]}
            """,
        ),
    )
}
