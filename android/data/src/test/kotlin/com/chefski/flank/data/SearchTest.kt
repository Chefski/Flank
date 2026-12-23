package com.chefski.flank.data

import com.chefski.flank.data.facts.SearchGrouping
import com.chefski.flank.data.facts.SearchPhase
import com.chefski.flank.data.facts.SearchQuery
import com.chefski.flank.data.facts.SearchSuggestions
import com.chefski.flank.data.model.SearchCategory
import com.chefski.flank.data.model.SearchDestination
import com.chefski.flank.data.model.SearchEntity
import com.chefski.flank.data.model.SearchEventKind
import com.chefski.flank.data.model.SearchSection
import com.chefski.flank.data.model.V2SearchItem
import com.chefski.flank.data.model.V2SearchPayload
import com.chefski.flank.data.model.V2SearchResults
import com.chefski.flank.data.model.V3EventSummary
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.prefs.InMemoryKeyValueStore
import com.chefski.flank.data.prefs.RecentSearchesStore
import com.chefski.flank.data.store.ListCache
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.RankedTeamDirectory
import com.chefski.flank.data.store.SearchStore
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SearchTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun entities(section: SearchSection): List<SearchEntity> =
        (section.rows as SearchSection.Rows.Entities).entities

    @Test
    fun decodesSearchPayloadAndGroupsInDisplayOrder() {
        val payload = decode<V2SearchPayload>(fixture("search"))
        val results = payload.segments.results

        assertEquals("sen", payload.segments.query)
        assertEquals(1, results.players.size)
        assertEquals(4, results.teams.size)
        assertEquals(1, results.events.size)

        val sections = SearchGrouping.sections(results, emptyList())
        assertEquals(
            listOf(SearchCategory.Teams, SearchCategory.Players, SearchCategory.Events),
            sections.map { it.category },
        )

        val teams = entities(sections[0])
        // The id-less hit is dropped and the duplicate keeps its first position.
        assertEquals(listOf(2, 20543), teams.map { it.vlrId })
        assertEquals("Sentinels", teams[0].name)
        assertEquals("https://owcdn.net/img/62875027c8e06.png", teams[0].image)
        assertFalse(teams[0].isInactive)

        // The scraper appends the "(inactive )" tag to the name and uses VLR.GG's placeholder logo.
        assertEquals("Team TenZ", teams[1].name)
        assertTrue(teams[1].isInactive)
        assertNull(teams[1].image)

        val player = entities(sections[1]).first()
        assertEquals(9, player.vlrId)
        assertNull("Silhouette placeholder should be dropped", player.image)

        val event = entities(sections[2]).first()
        assertEquals("Dec 4, 2025 to Dec 7, 2025 ⋅ $10,000", event.subtitle)
        // Older servers send no type; their event hits open the event page.
        assertEquals(SearchEventKind.Event, event.eventKind)
        assertTrue(event.opensEventDetail)
    }

    @Test
    fun seriesHitsOpenOnVlrAndKeepTheirOwnIdentity() {
        val results = decode<V2SearchPayload>(
            """
            {"status": 200, "segments": {"query": "champions", "results": {"events": [
                {"id": "2283", "name": "Valorant Champions 2025", "img": "", "description": "", "tag": "",
                 "type": "event", "url": "https://www.vlr.gg/event/2283/valorant-champions-2025"},
                {"id": "2283", "name": "Champions Tour", "img": "", "description": "", "tag": "",
                 "type": "series", "url": "https://www.vlr.gg/series/2283"},
                {"id": "77", "name": "Series without a link", "img": "", "description": "", "tag": "", "type": "series"},
                {"id": "78", "name": "Future kind", "img": "", "description": "", "tag": "",
                 "type": "circuit", "url": "https://www.vlr.gg/circuit/78"}
            ]}}}
            """,
        ).segments.results
        val events = entities(SearchGrouping.sections(results, emptyList()).single())

        // The event and the series share an ID but are different hits; the series without a URL
        // can't be opened and is dropped.
        assertEquals(listOf("Valorant Champions 2025", "Champions Tour", "Future kind"), events.map { it.name })
        assertEquals(3, events.map { it.id }.toSet().size)

        assertTrue(events[0].opensEventDetail)
        assertEquals(SearchEventKind.Series, events[1].eventKind)
        assertFalse(events[1].opensEventDetail)
        assertEquals("https://www.vlr.gg/series/2283", events[1].url)
        assertEquals(SearchEventKind.Other, events[2].eventKind)
        assertFalse(events[2].opensEventDetail)
    }

    @Test
    fun remoteQueryIsTrimmedAndLowercased() = runBlocking {
        assertEquals("sentinels", SearchQuery.remote("  Sentinels \n"))
        TestServer { emptyAnswer() }.use { server ->
            assertTrue(server.client.search(" Paper Rex ").isEmpty)
            assertEquals(listOf("/v2/search?q=paper%20rex"), server.targets)
        }
    }

    @Test
    fun missingResultListsDecodeAsEmpty() {
        val results =
            decode<V2SearchPayload>("""{"status": 200, "segments": {"query": "zz", "results": {"teams": null}}}""")
                .segments.results
        assertTrue(results.isEmpty)
        assertTrue(SearchGrouping.sections(results, emptyList()).isEmpty())
    }

    @Test
    fun localMatchesFilterByTeamOrEventAndDeduplicate() {
        val americas = match(1, listOf("Sentinels", "G2 Esports"), "Champions Tour 2026: Americas")
        val lists = listOf(listOf(americas), listOf(americas, match(2, listOf("Fnatic", "Team Heretics"), "Champions Tour 2026: EMEA")))
        fun ids(query: String) = SearchGrouping.matches(lists, query).map { it.id }

        assertEquals(listOf(1), ids("sentinels"))
        assertEquals(listOf(2), ids(" emea "))
        assertEquals(listOf(1, 2), ids("champions"))
        assertTrue(ids("  ").isEmpty())

        assertEquals(listOf(SearchCategory.Matches), SearchGrouping.sections(null, lists[0]).map { it.category })
    }

    @Test
    fun recentSearchesDeduplicateAndKeepTheNewestEight() {
        val store = RecentSearchesStore(InMemoryKeyValueStore())
        for (query in listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine")) store.record(query)
        assertEquals(RecentSearchesStore.LIMIT, store.load().size)
        assertEquals("nine", store.load().first())
        assertFalse("one" in store.load())

        store.record("  FOUR ")
        assertEquals("FOUR", store.load().first())
        assertEquals(1, store.load().count { it.equals("four", ignoreCase = true) })

        store.record("x")
        assertNotEquals("Queries under the minimum length aren't saved", "x", store.load().first())

        assertFalse("FOUR" in store.remove("FOUR"))
        store.clear()
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun rankedTeamIdPrefersExactActiveNameMatch() {
        val results = decode<V2SearchResults>(
            """
            {"teams": [
                {"id": "20543", "name": "Sentinels Jr", "tag": ""},
                {"id": "77", "name": "Leviatán (inactive )", "tag": "(inactive )"},
                {"id": "2", "name": "Sentinels", "tag": ""},
                {"id": "1", "name": "LEVIATÁN", "tag": ""}
            ]}
            """,
        )
        assertEquals(2, RankedTeamDirectory.bestTeamId("Sentinels", results))
        // Case and accents are ignored, and an active team beats an inactive one.
        assertEquals(1, RankedTeamDirectory.bestTeamId("leviatan", results))
        // Several hits and none named exactly: no guess.
        assertNull(RankedTeamDirectory.bestTeamId("Sen", results))

        // A single hit with a different name is not accepted as the team.
        val single = V2SearchResults(teams = listOf(V2SearchItem(id = "5", name = "100 Thieves")))
        assertNull(RankedTeamDirectory.bestTeamId("100T", single))

        // Two active teams with the same name: ambiguous, so no guess.
        val duplicate = V2SearchResults(
            teams = listOf(V2SearchItem(id = "8", name = "Phoenix"), V2SearchItem(id = "9", name = "Phoenix")),
        )
        assertNull(RankedTeamDirectory.bestTeamId("Phoenix", duplicate))
    }

    @Test
    fun rankedTeamIdIsLookedUpOnce() = runBlocking {
        TestServer {
            response("""{"status": "success", "data": {"segments": {"results": {"teams": [{"id": "1", "name": "LEVIATÁN"}]}}}}""")
        }.use { server ->
            val preferences = InMemoryKeyValueStore()
            assertEquals(1, RankedTeamDirectory(server.client, preferences).resolveId("Leviatán"))
            val relaunched = RankedTeamDirectory(server.client, preferences)
            assertEquals(1, relaunched.cachedId(" leviatan "))
            assertEquals(1, relaunched.resolveId("Leviatán"))
            assertNull(relaunched.resolveId("Nobody"))
            assertEquals(2, server.targets.size)
        }
    }

    @Test
    fun suggestedEventsPutLiveFirstAndDeduplicate() {
        val live = decode<List<V3EventSummary>>(
            """[{"id": 10, "name": "Kickoff - Europe", "status": "ongoing", "url": "/event/10"}]""",
        )
        val upcoming = decode<List<V3EventSummary>>(
            """
            [
                {"id": 10, "name": "VCT Kickoff - Europe", "status": "ongoing", "url": "/event/10", "date_text": "Nov 25—Dec 5"},
                {"id": 11, "name": "VCT Kickoff - Brazil", "status": "ongoing", "url": "/event/11", "date_text": "Nov 20—Dec 6"},
                {"id": 12, "name": "Champions", "status": "upcoming", "url": "/event/12"}
            ]
            """,
        )
        val liveMatches = decode<List<V3Match>>(
            """
            [{"id": 1, "source": "live", "url": "/1", "status": "live",
              "event": {"id": 20, "name": "Kickoff - LATAM South", "stage": "Playoffs"}, "teams": []}]
            """,
        )

        val events = SearchSuggestions.events(live, upcoming, liveMatches)
        assertEquals(listOf(10, 20, 11), events.map { it.id })
        assertEquals(listOf(true, true, false), events.map { it.isLive })
        // A live event takes the upcoming list's full name and dates.
        assertEquals("VCT Kickoff - Europe", events[0].name)
        assertEquals("Nov 25—Dec 5", events[0].detail)
        assertEquals("Playoffs", events[1].detail)
        assertEquals("Nov 20—Dec 6", events[2].detail)

        assertEquals(1, SearchSuggestions.events(live, upcoming, liveMatches, limit = 1).size)
    }

    @Test
    fun searchEntitiesMapToDestinations() {
        val team = SearchEntity(SearchCategory.Teams, vlrId = 2, name = "Sentinels", image = "logo.png")
        assertEquals(SearchDestination.Team(2, "Sentinels", "logo.png"), SearchDestination.of(team))
        val player = SearchEntity(SearchCategory.Players, vlrId = 9, name = "TenZ")
        assertEquals(SearchDestination.Player(9, "TenZ"), SearchDestination.of(player))
        val series = SearchEntity(SearchCategory.Events, vlrId = 3, name = "VCT", eventKind = SearchEventKind.Series)
        assertNull("Series open on VLR.GG, not in the app", SearchDestination.of(series))
    }

    @Test
    fun searchShowsSavedMatchesAndRemembersAnswers() = runBlocking {
        var isFailing = false
        TestServer { if (isFailing) response(code = 503) else emptyAnswer() }.use { server ->
            val cache = ListCache(folder.root)
            cache.save(listOf(match(1, listOf("Sentinels", "G2"), "Americas")), ListCache.matchesKey("upcoming"))
            val store = SearchStore(server.client, cache, RecentSearchesStore(InMemoryKeyValueStore()))
            fun phase(query: String) = SearchPhase.of(query, store.state.value)

            store.search("s")
            assertEquals(SearchPhase.KeepTyping, phase("s"))
            assertTrue(server.targets.isEmpty())

            store.search("Sentinels", debounce = false)
            assertEquals(listOf(SearchCategory.Matches), store.state.value.sections.map { it.category })
            assertEquals(ListLoadState.Loaded, store.state.value.loadState)
            store.search(" SENTINELS ")
            assertEquals("Another spelling of an answered query", 1, server.targets.size)
            assertEquals(SearchPhase.Results, phase("someone else"))

            store.search("nobody", debounce = false)
            assertEquals(SearchPhase.NothingFound, phase("nobody"))
            isFailing = true
            store.search("failing", debounce = false)
            assertTrue(phase("failing") is SearchPhase.Failed)

            // A query that is typed over never reaches the server.
            val typing = launch { store.search("typing") }
            delay(50)
            typing.cancelAndJoin()
            assertEquals(3, server.targets.size)
            assertEquals("failing", store.state.value.resultsQuery)
        }
    }

    private fun emptyAnswer() =
        response("""{"status": "success", "data": {"status": 200, "segments": {"query": "", "results": {}}}}""")

    private fun match(id: Int, teams: List<String>, event: String): V3Match {
        val names = teams.joinToString(", ") { """{"name": "$it"}""" }
        return decode(
            """
            {"id": $id, "source": "upcoming", "url": "/$id", "status": "scheduled", "event": {"name": "$event"},
             "teams": [$names]}
            """,
        )
    }
}
