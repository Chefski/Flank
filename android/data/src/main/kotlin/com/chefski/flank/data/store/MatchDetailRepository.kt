package com.chefski.flank.data.store

import com.chefski.flank.data.api.ApiAnswer
import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.model.V3MatchDetail
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

data class V3MatchDetailResult(
    val detail: V3MatchDetail,
    val isStale: Boolean,
    /** When it was asked for, so of two answers it is clear which one is newer. */
    val askedAt: Instant,
)

/**
 * Shared, de-duplicated access to match details. The app needs just one.
 *
 * Full and light details are cached separately: a light one (no per-map performance or
 * economy) is never returned where the full detail was asked for, while a fresh full one also
 * answers light requests.
 *
 * @param cacheTtl How long a detail stays fresh.
 * @param liveCacheTtl How long a live match (or a scheduled one past its start time) stays
 *   fresh; matches the API's 30 s edge cache for live scores.
 */
class MatchDetailRepository(
    private val clock: Clock = Clock.systemUTC(),
    private val cacheTtl: Duration = Duration.ofMinutes(5),
    private val liveCacheTtl: Duration = Duration.ofSeconds(30),
    private val loader: suspend (id: Int, light: Boolean) -> ApiAnswer<V3MatchDetail>,
) {
    constructor(client: VlrApiClient, clock: Clock = Clock.systemUTC()) :
        this(clock, loader = { id, light -> client.fetchMatchDetail(id, light) })

    private data class Key(val id: Int, val light: Boolean)

    private class CacheEntry(val detail: V3MatchDetail, val askedAt: Instant, val storedAt: Instant)

    private class InFlight(val key: Key, val askedAt: Instant, val answer: Deferred<ApiAnswer<V3MatchDetail>>) {
        var waiters = 0
    }

    // Requests are shared, so none of them belongs to the screen that asked first.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val cache = HashMap<Key, CacheEntry>()
    private val inFlight = HashMap<Key, InFlight>()

    /**
     * @param light Accept a detail without per-map performance and economy, for logos, status
     *   and start times in lists.
     */
    suspend fun detail(id: Int, light: Boolean = false, forceRefresh: Boolean = false): V3MatchDetailResult {
        val now = clock.instant()
        val fullKey = Key(id, light = false)
        val key = Key(id, light)

        val staleEntry: CacheEntry?
        val request: InFlight
        synchronized(lock) {
            // A light request is happy with a full detail; a full request never takes a light one.
            val cached = setOf(fullKey, key).mapNotNull { cache[it] }
            if (!forceRefresh) {
                cached.firstOrNull { isFresh(it, now) }
                    ?.let { return V3MatchDetailResult(it.detail, isStale = false, askedAt = it.askedAt) }
            }
            staleEntry = cached.maxByOrNull { it.storedAt }
            // A full request already on its way answers a light one too.
            request = inFlight[fullKey] ?: inFlight[key]
                ?: InFlight(key, now, scope.async { loader(id, light) }).also { inFlight[key] = it }
            request.waiters += 1
        }

        val result = try {
            attempt { request.answer.await() }
        } finally {
            leave(request)
        }

        val answer = result.getOrElse { error ->
            if (staleEntry == null) throw error
            return V3MatchDetailResult(staleEntry.detail, isStale = true, askedAt = staleEntry.askedAt)
        }
        // How old the API's own copy is isn't known, so a recent one of ours wins.
        if (answer.isStale && staleEntry != null &&
            Duration.between(staleEntry.storedAt, clock.instant()) < cacheTtl
        ) {
            return V3MatchDetailResult(staleEntry.detail, isStale = true, askedAt = staleEntry.askedAt)
        }
        // A repeated answer is never fresh, but there to fall back on if the next request fails.
        val storedAt = if (answer.isStale) Instant.EPOCH else clock.instant()
        synchronized(lock) { cache[request.key] = CacheEntry(answer.value, request.askedAt, storedAt) }
        return V3MatchDetailResult(answer.value, answer.isStale, request.askedAt)
    }

    fun removeAllCachedDetails() = synchronized(lock) { cache.clear() }

    private fun isFresh(entry: CacheEntry, now: Instant): Boolean {
        val ttl = if (entry.detail.mayBeLive(now)) minOf(liveCacheTtl, cacheTtl) else cacheTtl
        return Duration.between(entry.storedAt, now) < ttl
    }

    /** The last one to leave ends the request; nobody is left to read its answer. */
    private fun leave(request: InFlight) {
        val isLast = synchronized(lock) {
            request.waiters -= 1
            if (request.waiters == 0 && inFlight[request.key] === request) inFlight.remove(request.key)
            request.waiters == 0
        }
        if (isLast) request.answer.cancel(CancellationException("Nobody is waiting for it"))
    }
}
