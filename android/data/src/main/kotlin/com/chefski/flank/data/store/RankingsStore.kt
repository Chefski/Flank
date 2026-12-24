package com.chefski.flank.data.store

import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.model.PlayerStats
import com.chefski.flank.data.model.Rankings
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class RankingsState(
    val rankings: List<Rankings> = emptyList(),
    val loadState: ListLoadState = ListLoadState.Idle,
    /** The region [rankings] belong to, or null before the first one was asked for. */
    val region: String? = null,
)

/** Team rankings of one region at a time. */
class RankingsStore(
    private val client: VlrApiClient,
    private val cache: ListCache,
) {
    private val _state = MutableStateFlow(RankingsState())
    val state: StateFlow<RankingsState> = _state.asStateFlow()

    /**
     * Bumped per fetch so a slower, older request (e.g. a pull-to-refresh for the previous
     * region) can't overwrite the selection the user switched to.
     */
    private val latestRequest = AtomicInteger()

    suspend fun fetch(region: String) {
        val request = latestRequest.incrementAndGet()
        val saved = cache.load<List<Rankings>>(ListCache.rankingsKey(region)).orEmpty()
        updateIfLatest(request) {
            RankingsState(saved, if (saved.isEmpty()) ListLoadState.Loading else ListLoadState.Loaded, region)
        }
        attempt { client.fetchRankings(region) }
            .onSuccess { rankings ->
                if (rankings.isEmpty()) {
                    updateIfLatest(request) {
                        if (it.rankings.isEmpty()) it.copy(loadState = ListLoadState.Empty) else it
                    }
                } else if (updateIfLatest(request) { RankingsState(rankings, ListLoadState.Loaded, region) }) {
                    cache.save(rankings, ListCache.rankingsKey(region))
                }
            }
            .onFailure { error ->
                updateIfLatest(request) {
                    it.copy(loadState = ListLoadState.afterFailure(error, hasContent = it.rankings.isNotEmpty()))
                }
            }
    }

    private fun updateIfLatest(request: Int, transform: (RankingsState) -> RankingsState): Boolean {
        if (request != latestRequest.get()) return false
        _state.update(transform)
        return true
    }
}

data class StatsState(
    val stats: List<PlayerStats> = emptyList(),
    val loadState: ListLoadState = ListLoadState.Idle,
)

/** Player stats for one region and period at a time. */
class StatsStore(
    private val client: VlrApiClient,
    private val cache: ListCache,
) {
    private val _state = MutableStateFlow(StatsState())
    val state: StateFlow<StatsState> = _state.asStateFlow()

    /**
     * Bumped per fetch so a slower, older request (e.g. a pull-to-refresh for the previous
     * filters) can't overwrite the selection the user switched to.
     */
    private val latestRequest = AtomicInteger()

    /**
     * @param region A `StatsRegion.rawValue`.
     * @param timespan A `StatsPeriod.rawValue`.
     */
    suspend fun fetch(region: String, timespan: String) {
        val request = latestRequest.incrementAndGet()
        val cacheKey = "cachedPlayerStats.$region.$timespan"
        val saved = cache.load<List<PlayerStats>>(cacheKey).orEmpty()
        updateIfLatest(request) {
            StatsState(saved, if (saved.isEmpty()) ListLoadState.Loading else ListLoadState.Loaded)
        }
        attempt { client.fetchStats(region, timespan) }
            .onSuccess { stats ->
                if (updateIfLatest(request) { StatsState(stats, ListLoadState.of(stats)) }) {
                    cache.save(stats, cacheKey)
                }
            }
            .onFailure { error ->
                updateIfLatest(request) {
                    it.copy(loadState = ListLoadState.afterFailure(error, hasContent = it.stats.isNotEmpty()))
                }
            }
    }

    private fun updateIfLatest(request: Int, transform: (StatsState) -> StatsState): Boolean {
        if (request != latestRequest.get()) return false
        _state.update(transform)
        return true
    }
}
