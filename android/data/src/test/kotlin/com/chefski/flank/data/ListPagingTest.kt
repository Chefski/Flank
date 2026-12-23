package com.chefski.flank.data

import com.chefski.flank.data.model.Identifiable
import com.chefski.flank.data.model.V3MatchQuery
import com.chefski.flank.data.store.ListCache
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.ListPaging
import com.chefski.flank.data.store.MatchListStore
import com.chefski.flank.data.store.NewsStore
import com.chefski.flank.data.store.isNearEnd
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Paging of results and news, through the real stores and a server of our own. */
class ListPagingTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val servers = mutableListOf<PagingServer>()

    @After
    fun closeServers() = servers.forEach { it.close() }

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { block() }

    // Results

    @Test
    fun loadsOnePageAtATimeAndDropsMatchesThatShiftedPages() = test {
        val server = server(1 to listOf(9, 8, 7), 2 to listOf(7, 6, 6, 5), 3 to listOf(4))
        val store = resultsStore(server)

        store.fetch()
        store.loadMore()
        assertEquals(listOf(9, 8, 7, 6, 5), store.ids)

        store.loadMore()
        assertEquals(listOf(9, 8, 7, 6, 5, 4), store.ids)
        assertEquals(
            listOf("q=results", "q=results&from_page=2&to_page=2", "q=results&from_page=3&to_page=3"),
            server.queries,
        )
    }

    @Test
    fun emptyPageEndsTheList() = test {
        val server = server(1 to listOf(2), 2 to listOf(1))
        val store = resultsStore(server)

        store.fetch()
        assertTrue(store.paging.canLoadMore)
        store.loadMore()
        store.loadMore()
        assertFalse(store.paging.canLoadMore)
        assertNull(store.paging.error)

        store.loadMore()
        assertEquals("The end must not be asked for again", 3, server.queries.size)
        assertEquals(listOf(2, 1), store.ids)
    }

    @Test
    fun pageOfKnownMatchesMovesOnToTheNextPage() = test {
        // A page's worth of new results arrived since page 1 loaded.
        val store = resultsStore(server(1 to listOf(4, 3), 2 to listOf(4, 3), 3 to listOf(2, 1)))

        store.fetch()
        store.loadMore()

        assertEquals(listOf(4, 3, 2, 1), store.ids)
        assertTrue(store.paging.canLoadMore)
    }

    @Test
    fun severalRepeatedPagesWaitForATapInsteadOfEndingTheList() = test {
        // Pages 2 to 5 repeat page 1; older matches only start on page 6.
        val server = server(1 to listOf(4, 3), 6 to listOf(2, 1), fallback = listOf(4, 3))
        val store = resultsStore(server)

        store.fetch()
        store.loadMore(automatic = true)
        assertEquals("Page 1, then three repeats", 4, server.queries.size)
        assertTrue(store.paging.canLoadMore)
        assertFalse(store.paging.isLoadingMore)

        store.loadMore(automatic = true)
        assertEquals("Scrolling must not go on", 4, server.queries.size)

        store.loadMore()
        assertEquals(6, server.queries.size)
        assertEquals(listOf(4, 3, 2, 1), store.ids)
    }

    @Test
    fun revisitsThatAddSeveralPagesStillReachOlderMatches() = test {
        val server = server(1 to listOf(4, 3), 2 to listOf(2, 1))
        val store = resultsStore(server)
        store.fetch()
        store.loadMore()

        // Four visits add a page's worth each, overlapping the last.
        for (newest in 5..11 step 2) {
            server.pages[1] = listOf(newest + 1, newest, newest - 1)
            store.fetch(keepingOlderPages = true)
        }
        assertEquals((12 downTo 1).toList(), store.ids)

        for (page in 2..6) server.pages[page] = listOf(12 - 2 * (page - 1), 11 - 2 * (page - 1))
        server.pages[7] = listOf(0)
        store.loadMore(automatic = true)
        assertTrue(store.paging.canLoadMore)
        store.loadMore()
        assertEquals(0, store.ids.last())
    }

    @Test
    fun failedPageKeepsMatchesAndOnlyATapRetries() = test {
        val server = server(1 to listOf(2), 2 to listOf(1))
        val store = resultsStore(server)
        store.fetch()

        server.failingPages = setOf(2)
        store.loadMore(automatic = true)
        assertEquals(listOf(2), store.ids)
        assertEquals(ListLoadState.Loaded, store.state.value.loadState)
        assertNotNull(store.paging.error)
        assertFalse(store.paging.isLoadingMore)

        // Scrolling around after a failure must not keep asking.
        store.loadMore(automatic = true)
        assertEquals(2, server.queries.size)

        server.failingPages = emptySet()
        store.loadMore()
        assertEquals(listOf(2, 1), store.ids)
        assertNull(store.paging.error)
    }

    @Test
    fun refreshDuringAPageLoadDropsThePage() = test {
        val server = server(1 to listOf(3), 2 to listOf(2))
        val store = resultsStore(server)
        store.fetch()

        val release = server.hold(2)
        val pageLoad = launch { store.loadMore() }
        server.waitForRequest(2)
        assertTrue(store.paging.isLoadingMore)

        server.pages[1] = listOf(4, 3)
        store.fetch()
        assertFalse(store.paging.isLoadingMore)

        release()
        pageLoad.join()
        assertEquals("The old list's page 2 must not land in the new list", listOf(4, 3), store.ids)

        // The refreshed list still pages from 2.
        store.loadMore()
        assertEquals(listOf(4, 3, 2), store.ids)
    }

    @Test
    fun noPageLoadsWhileRefreshing() = test {
        val server = server(1 to listOf(3), 2 to listOf(2))
        val store = resultsStore(server)
        store.fetch()

        val release = server.hold(1)
        val refresh = launch { store.fetch() }
        server.waitForRequest(1, count = 2)
        store.loadMore()
        assertEquals(2, server.queries.size)

        release()
        refresh.join()
        assertTrue(store.paging.canLoadMore)
        assertFalse(store.paging.isRefreshing)
    }

    @Test
    fun pullToRefreshGoesBackToPageOneButARevisitKeepsPages() = test {
        val server = server(1 to listOf(4, 3), 2 to listOf(2, 1))
        val store = resultsStore(server)
        store.fetch()
        store.loadMore()

        // Back from a match: the new result goes on top and the older page stays.
        server.pages[1] = listOf(5, 4)
        store.fetch(keepingOlderPages = true)
        assertEquals(listOf(5, 4, 3, 2, 1), store.ids)

        store.fetch()
        assertEquals(listOf(5, 4), store.ids)
        assertTrue(store.paging.canLoadMore)
    }

    @Test
    fun revisitStartsOverWhenNewestPageDoesNotReachTheLoadedOnes() = test {
        val server = server(1 to listOf(4, 3), 2 to listOf(2, 1))
        val store = resultsStore(server)
        store.fetch()
        store.loadMore()

        server.pages[1] = listOf(9, 8)
        server.pages[2] = listOf(7, 6)
        store.fetch(keepingOlderPages = true)
        assertEquals("Keeping the old pages would hide 7 to 5", listOf(9, 8), store.ids)
        store.loadMore()
        assertEquals(listOf(9, 8, 7, 6), store.ids)
    }

    @Test
    fun failedRefreshKeepsLoadedPages() = test {
        val server = server(1 to listOf(3), 2 to listOf(2), 3 to listOf(1))
        val store = resultsStore(server)
        store.fetch()
        store.loadMore()

        server.failingPages = setOf(1)
        store.fetch()
        assertEquals(listOf(3, 2), store.ids)
        assertTrue(store.state.value.loadState.isShowingSaved)

        store.loadMore()
        assertEquals(listOf(3, 2, 1), store.ids)
    }

    @Test
    fun onlyTheFirstPageIsSavedAndASavedListDoesNotPage() = test {
        val server = server(1 to listOf(3), 2 to listOf(2))
        val store = resultsStore(server)
        store.fetch()
        store.loadMore()

        val relaunched = resultsStore(server)
        assertEquals(ListLoadState.Idle, relaunched.state.value.loadState)
        relaunched.loadSaved()
        assertEquals(listOf(3), relaunched.ids)
        assertEquals(ListLoadState.Loaded, relaunched.state.value.loadState)
        relaunched.loadMore()
        assertEquals("Today's page 2 doesn't continue a saved list", 2, server.queries.size)
    }

    @Test
    fun savedListHoldsEachMatchOnce() = test {
        val server = server(1 to listOf(3, 3, 2))
        resultsStore(server).fetch()

        val relaunched = resultsStore(server)
        relaunched.loadSaved()
        assertEquals(listOf(3, 2), relaunched.ids)
    }

    @Test
    fun liveMatchesDoNotPage() = test {
        val store = MatchListStore(V3MatchQuery.LiveScore, server(1 to listOf(3), 2 to listOf(2)).client, cache())
        store.fetch()
        assertFalse(store.paging.canLoadMore)
    }

    // Cancelling

    @Test
    fun cancelledLoadsLeaveNoErrorAndNothingStuck() = test {
        val server = server(1 to listOf(3), 2 to listOf(2))
        val clock = TestClock(java.time.Instant.EPOCH)
        val store = MatchListStore(V3MatchQuery.Results, server.client, cache(), clock)
        store.fetch()
        val finishedAt = store.state.value.lastFetchFinishedAt

        clock.advance(60)
        val releasePage = server.hold(2)
        val pageLoad = launch { store.loadMore() }
        server.waitForRequest(2)
        pageLoad.cancelAndJoin()
        assertFalse(store.paging.isLoadingMore)
        assertNull(store.paging.error)

        val releaseList = server.hold(1)
        val refresh = launch { store.fetch() }
        server.waitForRequest(1, count = 2)
        refresh.cancelAndJoin()
        assertFalse(store.paging.isRefreshing)
        assertEquals(ListLoadState.Loaded, store.state.value.loadState)
        assertEquals("It brought nothing new, so the next poll is still due", finishedAt, store.state.value.lastFetchFinishedAt)

        releasePage()
        releaseList()
        store.loadMore()
        assertEquals(listOf(3, 2), store.ids)
    }

    @Test
    fun repeatedAnswerIsShownButDoesNotCountAsFresh() = test {
        val server = server(1 to listOf(3))
        val clock = TestClock(java.time.Instant.EPOCH)
        val store = MatchListStore(V3MatchQuery.Results, server.client, cache(), clock)
        store.fetch()
        clock.advance(60)
        server.pages[1] = listOf(4, 3)
        server.isStale = true
        store.fetch()
        assertEquals(listOf(4, 3), store.ids)
        assertEquals(java.time.Instant.EPOCH, store.state.value.lastFreshAt)
        assertEquals(clock.now, store.state.value.lastFetchFinishedAt)
    }

    // News

    @Test
    fun newsPagesUntilTheApiSaysThereIsNoNext() = test {
        val server = server(1 to listOf(4, 3), 2 to listOf(3, 2), 3 to listOf(1), lastPage = 3)
        val store = NewsStore(server.client, cache())
        fun ids() = store.state.value.articles.map { it.id }

        store.fetch()
        store.loadMore()
        assertEquals(listOf(4, 3, 2), ids())
        store.loadMore()
        assertEquals(listOf(4, 3, 2, 1), ids())
        assertFalse(store.state.value.paging.canLoadMore)

        store.loadMore()
        assertEquals(listOf("page=1", "page=2", "page=3"), server.queries)
    }

    @Test
    fun newsPageFailureThenRetry() = test {
        val server = server(1 to listOf(2), 2 to listOf(1))
        val store = NewsStore(server.client, cache())
        store.fetch()

        server.failingPages = setOf(2)
        store.loadMore()
        assertEquals(listOf(2), store.state.value.articles.map { it.id })
        assertNotNull(store.state.value.paging.error)

        server.failingPages = emptySet()
        store.loadMore()
        assertEquals(listOf(2, 1), store.state.value.articles.map { it.id })
    }

    // Rules

    private data class Row(override val id: Int) : Identifiable

    @Test
    fun pagingStopsAtTheLastPageTheApiAccepts() {
        val start = ListPaging(maximumPage = 2).beginRefresh()
        val first = start.paging.applyFirstPage(listOf(Row(1)), start.refresh, emptyList(), keepingOlderPages = false)!!
        val page = first.paging.endRefresh().beginPage(automatic = true)!!

        assertNull("One page at a time", page.paging.beginPage(automatic = false))
        val loaded = page.paging.finishPage(listOf(Row(2)), page.request, first.items)
        assertEquals(listOf(Row(2)), loaded.newItems)
        assertFalse(loaded.paging.canLoadMore)
    }

    @Test
    fun olderRefreshCannotReplaceANewerOne() {
        val older = ListPaging(maximumPage = 100).beginRefresh()
        val newer = older.paging.beginRefresh()

        val applied = newer.paging.applyFirstPage(listOf(Row(2)), newer.refresh, emptyList(), keepingOlderPages = false)
        assertEquals(listOf(Row(2)), applied?.items)
        assertNull(
            applied?.paging?.applyFirstPage(listOf(Row(1)), older.refresh, emptyList(), keepingOlderPages = false),
        )
    }

    @Test
    fun nearEnd() {
        val rows = (1..20).map(::Row)
        assertFalse(rows.isNearEnd(Row(12)))
        assertTrue(rows.isNearEnd(Row(13)))
        assertTrue(rows.isNearEnd(Row(20)))
        assertTrue(rows.take(3).isNearEnd(Row(1)))
    }

    private val MatchListStore.ids: List<Int> get() = state.value.matches.map { it.id }
    private val MatchListStore.paging: ListPaging get() = state.value.paging

    private fun cache() = ListCache(folder.root)

    private fun resultsStore(server: PagingServer) = MatchListStore(V3MatchQuery.Results, server.client, cache())

    private fun server(
        vararg pages: Pair<Int, List<Int>>,
        fallback: List<Int> = emptyList(),
        lastPage: Int? = null,
    ) = PagingServer(pages.toMap(), fallback, lastPage).also { servers += it }
}

/** Serves pages of ids as match or news lists. A held page is answered when released. */
private class PagingServer(pages: Map<Int, List<Int>>, private val fallback: List<Int>, private val lastPage: Int?) :
    AutoCloseable {
    val pages = java.util.concurrent.ConcurrentHashMap(pages)

    @Volatile
    var failingPages = emptySet<Int>()

    @Volatile
    var isStale = false

    private val held = java.util.concurrent.ConcurrentHashMap<Int, CountDownLatch>()
    private val server = TestServer(::answer)
    val client get() = server.client
    val queries: List<String> get() = server.targets.map { it.substringAfter('?') }

    /** Returns what releases it. */
    fun hold(page: Int): () -> Unit {
        val latch = CountDownLatch(1)
        held[page] = latch
        return {
            held.remove(page)
            latch.countDown()
        }
    }

    suspend fun waitForRequest(page: Int, count: Int = 1) = withTimeout(5_000) {
        while (server.targets.count { page(it) == page } < count) delay(5)
    }

    override fun close() {
        held.values.forEach { it.countDown() }
        server.close()
    }

    private fun page(target: String): Int =
        Regex("(?:from_)?page=(\\d+)").find(target)?.groupValues?.get(1)?.toInt() ?: 1

    private fun answer(request: RecordedRequest): MockResponse {
        val page = page(request.target)
        held[page]?.await(10, TimeUnit.SECONDS)
        val isNews = "/news" in request.target
        val rows = (pages[page] ?: fallback).joinToString(",") { if (isNews) article(it) else match(it) }
        val meta = if (isNews) {
            """{"page": $page, "has_next": ${lastPage?.let { page < it }}}"""
        } else {
            """{"query": "results"}"""
        }
        return response(
            """{"api_version": "3", "data": [$rows], "meta": $meta}""",
            code = if (page in failingPages) 502 else 200,
            isStale = isStale,
        )
    }

    private fun match(id: Int) = """
        {"id": $id, "source": "results", "url": "https://www.vlr.gg/$id", "status": "completed",
         "event": {"name": "Event"}, "teams": []}
    """

    private fun article(id: Int) =
        """{"id": $id, "slug": "a", "title": "Article $id", "url": "https://www.vlr.gg/$id"}"""
}
