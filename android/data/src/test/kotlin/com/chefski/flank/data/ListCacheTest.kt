package com.chefski.flank.data

import com.chefski.flank.data.api.TransportFailure
import com.chefski.flank.data.api.VlrApiException
import com.chefski.flank.data.model.V2TeamProfile
import com.chefski.flank.data.store.ListCache
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.ProfileState
import com.chefski.flank.data.store.RankingsStore
import com.chefski.flank.data.store.StatsStore
import com.chefski.flank.data.store.TeamProfileStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ListCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun listCacheRoundTrips() = runBlocking {
        val directory = File(folder.root, "not/there/yet")
        val cache = ListCache(directory)

        cache.save(listOf("Gamma"), "v3.news.page.1")
        assertEquals(listOf("Gamma"), cache.load<List<String>>("v3.news.page.1"))
        cache.save(listOf("Delta"), "v3.news.page.1")
        assertEquals(listOf("Delta"), cache.load<List<String>>("v3.news.page.1"))
        assertEquals("Nothing else is left behind", listOf("v3.news.page.1.json"), directory.list()?.toList())

        assertNull(cache.load<List<String>>("missing"))
        File(directory, "broken.json").writeText("[\"half")
        assertNull(cache.load<List<String>>("broken"))
    }

    @Test
    fun failedLoadKeepsCachedContentVisible() {
        val error = VlrApiException.Transport(TransportFailure.Offline)
        assertEquals(
            ListLoadState.ShowingSaved(error.message, isOffline = true),
            ListLoadState.afterFailure(error, hasContent = true),
        )
        // A server error with saved content must not be reported as being offline.
        val serverError = VlrApiException.HttpStatus(502)
        assertEquals(
            ListLoadState.ShowingSaved(serverError.message, isOffline = false),
            ListLoadState.afterFailure(serverError, hasContent = true),
        )
        assertEquals(
            ListLoadState.Failed(error.message, retryable = true),
            ListLoadState.afterFailure(error, hasContent = false),
        )
        assertEquals(
            ListLoadState.Failed(VlrApiException.InvalidResponse.message, retryable = false),
            ListLoadState.afterFailure(VlrApiException.InvalidResponse, hasContent = false),
        )
    }

    @Test
    fun rankingsAndStatsFallBackOnWhatWasSavedForTheSameFilters() = runBlocking {
        var isFailing = false
        val ranking = """{"rank": "1", "team": "Sentinels", "country": "Canada", "record": "3–1", "logo": "//a.png"}"""
        TestServer { request ->
            val body = if ("rankings" in request.target) ranking else statsRow
            response("""{"status": "success", "data": {"status": 200, "segments": [$body]}}""", if (isFailing) 503 else 200)
        }.use { server ->
            val rankings = RankingsStore(server.client, ListCache(folder.root))
            rankings.fetch("na")
            assertEquals("Sentinels", rankings.state.value.rankings.single().team)
            val stats = StatsStore(server.client, ListCache(folder.root))
            stats.fetch("all", "30")
            assertEquals("berryx", stats.state.value.stats.single().player)

            isFailing = true
            val relaunched = RankingsStore(server.client, ListCache(folder.root))
            relaunched.fetch("na")
            assertEquals("na", relaunched.state.value.region)
            assertEquals(1, relaunched.state.value.rankings.size)
            assertTrue(relaunched.state.value.loadState.isShowingSaved)
            relaunched.fetch("eu")
            assertTrue("Another region's teams don't stand in", relaunched.state.value.rankings.isEmpty())
            assertTrue(relaunched.state.value.loadState.isFailed)
            stats.fetch("all", "90")
            assertTrue(stats.state.value.stats.isEmpty())
            assertTrue(stats.state.value.loadState.isFailed)
        }
    }

    @Test
    fun teamProfileKeepsLoadedContentOnReappearAndFailedRefresh() = runBlocking {
        var isFailing = false
        TestServer { request ->
            when {
                isFailing -> response(code = 503)
                "q=profile" in request.target ->
                    response("""{"status":"success","data":{"segments":[{"id":"42","name":"Alpha"}]}}""")
                else -> response("""{"status":"success","data":{"segments":[]}}""")
            }
        }.use { server ->
            val store = TeamProfileStore(42, server.client)
            fun name() = (store.state.value as? ProfileState.Loaded<V2TeamProfile>)?.profile?.name

            store.load()
            assertEquals("Alpha", name())
            assertEquals(2, server.targets.size)

            // Coming back to the screen must not refetch.
            store.load()
            assertEquals(2, server.targets.size)

            // A failed pull-to-refresh keeps the profile on screen.
            isFailing = true
            store.load(forceRefresh = true)
            assertEquals(4, server.targets.size)
            assertEquals("Alpha", name())

            val fresh = TeamProfileStore(42, server.client)
            fresh.load()
            assertEquals(ProfileState.Failed(VlrApiException.HttpStatus(503).message, retryable = true), fresh.state.value)
        }
    }

    @Test
    fun halfAFailedRefreshKeepsThatHalfOfTheProfile() = runBlocking {
        var failing = ""
        var name = "Alpha"
        TestServer { request ->
            when {
                failing.isNotEmpty() && failing in request.target -> response(code = 503)
                "q=profile" in request.target ->
                    response("""{"status":"success","data":{"segments":[{"id":"42","name":"$name"}]}}""")
                else -> response(
                    """{"status":"success","data":{"segments":[{"match_id":"7","team1":{"name":"Alpha"},"team2":{"name":"Gamma"}}]}}""",
                )
            }
        }.use { server ->
            val store = TeamProfileStore(42, server.client)
            fun loaded() = store.state.value as ProfileState.Loaded<V2TeamProfile>
            store.load()
            val first = loaded()
            assertEquals(1, first.matches.size)

            failing = "q=profile"
            store.load(forceRefresh = true)
            assertEquals(first, loaded())

            failing = "q=matches"
            name = "Beta"
            store.load(forceRefresh = true)
            assertEquals("Beta", loaded().profile?.name)
            assertEquals(first.matches, loaded().matches)
            assertEquals(null, loaded().matchIssue)

            // A half that never loaded still says why, until it does.
            val fresh = TeamProfileStore(42, server.client)
            fun issue() = (fresh.state.value as ProfileState.Loaded).matchIssue
            fresh.load()
            assertEquals(VlrApiException.HttpStatus(503).message, issue())
            fresh.load(forceRefresh = true)
            assertEquals(VlrApiException.HttpStatus(503).message, issue())
            failing = ""
            fresh.load(forceRefresh = true)
            assertEquals(null, issue())
        }
    }

    private val statsRow = """
        {"player": "berryx", "org": "", "agents": [], "rounds_played": "213", "rating": "1.25",
         "average_combat_score": "280.9", "kill_deaths": "1.38", "kill_assists_survived_traded": "69%",
         "average_damage_per_round": "178.0", "kills_per_round": "0.99", "assists_per_round": "0.16",
         "first_kills_per_round": "0.18", "first_deaths_per_round": "0.19", "headshot_percentage": "26%",
         "clutch_success_percentage": ""}
    """
}
