package com.chefski.flank.data

import com.chefski.flank.data.api.ApiAnswer
import com.chefski.flank.data.api.TransportFailure
import com.chefski.flank.data.api.VlrApiException
import com.chefski.flank.data.model.V3EntityMeta
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3Response
import com.chefski.flank.data.store.MatchDetailLoadState
import com.chefski.flank.data.store.MatchDetailRepository
import com.chefski.flank.data.store.MatchDetailStore
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchDetailRepositoryTest {
    private val live = detail("match-live")
    private val completed = detail("match-completed")
    private val scheduled = detail("match-scheduled")
    private val clock = TestClock(Instant.ofEpochSecond(1_785_400_000))
    private val calls = AtomicInteger()

    private fun detail(name: String) = decode<V3Response<V3MatchDetail, V3EntityMeta>>(fixture(name)).data

    private val offline = VlrApiException.Transport(TransportFailure.Offline)

    @Test
    fun repositoryDeduplicatesAndReusesCachedDetail() = runBlocking {
        val repository = MatchDetailRepository(clock) { id, _ ->
            assertEquals(completed.id, id)
            calls.incrementAndGet()
            delay(80)
            ApiAnswer(completed)
        }
        val first = async { repository.detail(completed.id) }
        val second = async { repository.detail(completed.id) }

        assertEquals(completed.id, first.await().detail.id)
        assertEquals(completed.id, second.await().detail.id)
        assertEquals(1, calls.get())

        assertFalse(repository.detail(completed.id).isStale)
        assertEquals(1, calls.get())
    }

    @Test
    fun repositoryCancelsUnderlyingRequestWhenLastWaiterCancels() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val repository = MatchDetailRepository(clock) { _, _ ->
            started.complete(Unit)
            try {
                awaitCancellation()
            } catch (error: CancellationException) {
                cancelled.complete(Unit)
                throw error
            }
        }
        val first = launch { repository.detail(712826) }
        val second = launch { repository.detail(712826) }
        started.await()
        delay(50)
        first.cancelAndJoin()
        assertFalse("Someone is still waiting for it", cancelled.isCompleted)
        second.cancelAndJoin()
        withTimeout(1_000) { cancelled.await() }
    }

    @Test
    fun expiredCacheFallsBackToStaleDetailOnNetworkError() = runBlocking {
        val repository = MatchDetailRepository(clock, cacheTtl = Duration.ofSeconds(300)) { _, _ ->
            if (calls.incrementAndGet() == 1) ApiAnswer(scheduled) else throw offline
        }
        assertFalse(repository.detail(scheduled.id).isStale)

        clock.advance(301)
        val stale = repository.detail(scheduled.id)
        assertTrue(stale.isStale)
        assertEquals(scheduled.id, stale.detail.id)
        assertEquals(2, calls.get())
    }

    @Test
    fun lightDetailIsCachedApartFromFullDetail() = runBlocking {
        val loads = mutableListOf<Boolean>()
        fun repository() = MatchDetailRepository(clock) { _, light ->
            synchronized(loads) { loads += light }
            ApiAnswer(completed)
        }

        // A light result never answers a request for the full detail…
        val repository = repository()
        repository.detail(completed.id, light = true)
        repository.detail(completed.id, light = true)
        assertEquals(listOf(true), loads)
        repository.detail(completed.id)
        assertEquals(listOf(true, false), loads)

        // …while a cached full detail answers a light request.
        val other = repository()
        other.detail(completed.id)
        other.detail(completed.id, light = true)
        assertEquals(listOf(true, false, false), loads)
    }

    @Test
    fun answerTheApiOnlyRepeatsCountsAsSavedAndIsAskedForAgain() = runBlocking {
        val repository = MatchDetailRepository(clock) { _, _ ->
            ApiAnswer(live, isStale = calls.incrementAndGet() == 1)
        }
        assertTrue(repository.detail(live.id).isStale)
        clock.advance(5)
        val fresh = repository.detail(live.id)
        assertFalse(fresh.isStale)
        assertEquals(clock.now, fresh.askedAt)
        clock.advance(5)
        val cached = repository.detail(live.id)
        assertEquals("Keeps the time of the answer, not of the question", fresh.askedAt, cached.askedAt)
    }

    @Test
    fun liveDetailExpiresAfterThirtySeconds() = runBlocking {
        val repository = MatchDetailRepository(clock) { _, _ ->
            calls.incrementAndGet()
            ApiAnswer(live)
        }
        repository.detail(live.id)
        clock.advance(20)
        repository.detail(live.id)
        assertEquals(1, calls.get())

        clock.advance(11)
        repository.detail(live.id)
        assertEquals(2, calls.get())
    }

    @Test
    fun repeatedAnswerIsThereToFallBackOn() = runBlocking {
        val repository = MatchDetailRepository(clock) { _, _ ->
            if (calls.incrementAndGet() == 1) ApiAnswer(live, isStale = true) else throw offline
        }
        repository.detail(live.id)
        assertTrue(repository.detail(live.id).isStale)
        assertEquals("A repeated answer is never fresh enough to skip asking", 2, calls.get())
    }

    @Test
    fun repeatedAnswerOnlyReplacesAnOldDetail() = runBlocking {
        val repository = MatchDetailRepository(clock) { _, _ ->
            ApiAnswer(live, isStale = calls.incrementAndGet() > 1)
        }
        val first = repository.detail(live.id)
        clock.advance(60)
        val recent = repository.detail(live.id)
        assertTrue(recent.isStale)
        assertEquals(first.askedAt, recent.askedAt)
        clock.advance(600)
        val later = repository.detail(live.id)
        assertTrue(later.isStale)
        assertEquals(clock.now, later.askedAt)
    }

    @Test
    fun matchPageKeepsItsDetailAndBacksOffWhileRefreshesFail() = runBlocking {
        val repository = MatchDetailRepository(clock) { _, _ ->
            if (calls.incrementAndGet() == 1) ApiAnswer(live) else throw offline
        }
        val store = MatchDetailStore(live.id, repository, clock)
        assertEquals(MatchDetailLoadState.Idle, store.state.value.loadState)

        store.load()
        val askedAt = clock.now
        assertEquals(MatchDetailLoadState.Loaded(live, isStale = false), store.state.value.loadState)
        assertEquals(askedAt, store.state.value.lastFreshAt)
        assertFalse(store.state.value.isFailing)

        clock.advance(40)
        store.load(forceRefresh = true)
        assertEquals(MatchDetailLoadState.Loaded(live, isStale = true), store.state.value.loadState)
        assertEquals("A saved copy isn't fresh", askedAt, store.state.value.lastFreshAt)
        assertEquals(clock.now, store.state.value.lastFetchFinishedAt)
        assertTrue(store.state.value.isFailing)
    }

    @Test
    fun matchPageSaysWhyItCouldNotLoad() = runBlocking {
        val store = MatchDetailStore(1, MatchDetailRepository(clock) { _, _ -> throw offline }, clock)
        store.load()
        assertEquals(
            MatchDetailLoadState.Failed("You’re offline. Check your connection and try again.", retryable = true),
            store.state.value.loadState,
        )
        assertNull(store.state.value.autoRefreshDelay(clock.now))
    }
}
