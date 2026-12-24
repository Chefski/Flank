package com.chefski.flank.data.store

import com.chefski.flank.data.api.canRetry
import com.chefski.flank.data.api.userMessage
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3MatchStatus
import java.time.Clock
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toKotlinDuration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** When the match screen refreshes itself. */
object MatchDetailAutoRefresh {
    /**
     * The API's edge cache holds live matches for 30 s, so polling at that rate adds no load
     * on vlr.gg.
     */
    val liveInterval: Duration = 30.seconds

    /** While refreshes keep failing (offline, rate limited, server down). */
    val failingInterval: Duration = 120.seconds

    /**
     * Time until the next automatic refresh, or null when the match won't change on its own
     * (completed, or no start time to wait for).
     *
     * Live matches, and scheduled ones past their start time, refresh every 30 s from when the
     * last fetch finished. A scheduled match waits until its start time.
     */
    fun delay(
        detail: V3MatchDetail,
        lastFetchFinishedAt: Instant?,
        isFailing: Boolean,
        now: Instant,
    ): Duration? {
        if (!detail.mayBeLive(now)) {
            if (detail.status != V3MatchStatus.Scheduled) return null
            return detail.startsAt?.takeIf { it > now }?.let { between(now, it) }
        }
        val interval = if (isFailing) failingInterval else liveInterval
        val elapsed = lastFetchFinishedAt?.let { between(it, now) } ?: interval
        return (interval - elapsed).coerceAtLeast(Duration.ZERO)
    }
}

private fun between(start: Instant, end: Instant): Duration =
    java.time.Duration.between(start, end).toKotlinDuration()

sealed interface MatchDetailLoadState {
    data object Idle : MatchDetailLoadState
    data object Loading : MatchDetailLoadState
    data class Loaded(val detail: V3MatchDetail, val isStale: Boolean) : MatchDetailLoadState
    data class Failed(val message: String, val retryable: Boolean) : MatchDetailLoadState
}

data class MatchDetailState(
    val loadState: MatchDetailLoadState = MatchDetailLoadState.Idle,
    /** When the last load finished, successful or not. */
    val lastFetchFinishedAt: Instant? = null,
    /** When the detail shown was asked for, unless it is only a saved copy. */
    val lastFreshAt: Instant? = null,
    /** Whether the last load failed, so automatic refreshes back off. */
    val isFailing: Boolean = false,
) {
    val detail: V3MatchDetail? get() = (loadState as? MatchDetailLoadState.Loaded)?.detail

    /** Time until the next automatic refresh, or null when none is needed. */
    fun autoRefreshDelay(now: Instant): Duration? =
        detail?.let { MatchDetailAutoRefresh.delay(it, lastFetchFinishedAt, isFailing, now) }
}

class MatchDetailStore(
    val matchId: Int,
    private val repository: MatchDetailRepository,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val _state = MutableStateFlow(MatchDetailState())
    val state: StateFlow<MatchDetailState> = _state.asStateFlow()

    suspend fun load(forceRefresh: Boolean = false) {
        // Content stays visible while a refresh is in flight.
        _state.update { if (it.detail != null) it else it.copy(loadState = MatchDetailLoadState.Loading) }

        attempt { repository.detail(matchId, forceRefresh = forceRefresh) }
            .onSuccess { result ->
                _state.update {
                    it.copy(
                        loadState = MatchDetailLoadState.Loaded(result.detail, result.isStale),
                        lastFetchFinishedAt = clock.instant(),
                        lastFreshAt = if (result.isStale) it.lastFreshAt else result.askedAt,
                        isFailing = result.isStale,
                    )
                }
            }
            .onFailure { error ->
                _state.update {
                    it.copy(
                        loadState = MatchDetailLoadState.Failed(error.userMessage, error.canRetry),
                        lastFetchFinishedAt = clock.instant(),
                        isFailing = true,
                    )
                }
            }
    }
}

/**
 * How often the Matches tab refreshes live scores, counted from when the last fetch finished.
 * Equal values mean the running poll loop can carry on.
 */
data class LiveScorePolling(
    /** Whether the app is in the foreground. */
    val isActive: Boolean,
    val interval: Duration,
) {
    constructor(isActive: Boolean, hasLiveMatches: Boolean, state: ListLoadState) :
        this(isActive, interval(hasLiveMatches, state))

    companion object {
        /**
         * The API's edge cache holds live scores for 30 s, so polling at that rate adds no load
         * on vlr.gg.
         */
        val liveInterval: Duration = 30.seconds

        /** Nothing live, or the last refresh failed (offline, rate limited, server down). */
        val idleInterval: Duration = 120.seconds

        fun interval(hasLiveMatches: Boolean, state: ListLoadState): Duration =
            if (state.isFailing || !hasLiveMatches) idleInterval else liveInterval
    }
}
