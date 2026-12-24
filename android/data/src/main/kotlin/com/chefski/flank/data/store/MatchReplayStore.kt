package com.chefski.flank.data.store

import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.api.canRetry
import com.chefski.flank.data.api.userMessage
import com.chefski.flank.data.model.MatchReplay
import com.chefski.flank.data.model.SavedMatchReplay
import java.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface MatchReplayState {
    data object Loading : MatchReplayState

    /** @property refreshFailure Set when a saved copy is shown because the refresh failed. */
    data class Loaded(val replay: MatchReplay, val refreshFailure: RefreshFailure? = null) : MatchReplayState

    data object Empty : MatchReplayState
    data class Failed(val message: String, val retryable: Boolean) : MatchReplayState
}

/** The round-by-round replay of one map. */
class MatchReplayStore(
    val matchId: Int,
    val gameId: Int,
    /** Whether the map is still being played, so a saved replay is never reused as is. */
    val isMapInProgress: Boolean,
    private val cache: ListCache,
    private val clock: Clock = Clock.systemUTC(),
    private val loader: suspend (matchId: Int, gameId: Int) -> MatchReplay?,
) {
    constructor(
        matchId: Int,
        gameId: Int,
        isMapInProgress: Boolean,
        client: VlrApiClient,
        cache: ListCache,
        clock: Clock = Clock.systemUTC(),
    ) : this(matchId, gameId, isMapInProgress, cache, clock, client::fetchMatchReplay)

    private val _state = MutableStateFlow<MatchReplayState>(MatchReplayState.Loading)
    val state: StateFlow<MatchReplayState> = _state.asStateFlow()

    private val cacheKey = "replay.$matchId.$gameId"
    private var savedCopy: SavedMatchReplay? = null

    /**
     * Shows the saved copy straight away when there is one. It is refreshed only when the map
     * is still in progress, the copy is old or incomplete, or [force] is set (pull to refresh,
     * retry).
     */
    suspend fun load(force: Boolean = false) {
        var shown = (state.value as? MatchReplayState.Loaded)?.replay
        if (shown == null) {
            _state.value = MatchReplayState.Loading
            savedCopy = cache.load(cacheKey)
            shown = savedCopy?.replay?.also { _state.value = MatchReplayState.Loaded(it) }
        }
        if (!force && savedCopy?.needsRefresh(isMapInProgress, clock.instant()) == false) return

        attempt { loader(matchId, gameId) }
            .onSuccess { replay ->
                if (replay == null || replay.rounds.isEmpty()) {
                    _state.value = if (shown == null) {
                        MatchReplayState.Empty
                    } else {
                        val message = "VLR.GG didn’t return this replay just now."
                        MatchReplayState.Loaded(shown, RefreshFailure(message, isOffline = false))
                    }
                    return
                }
                _state.value = MatchReplayState.Loaded(replay)
                val saved = SavedMatchReplay(replay, savedAt = clock.instant(), isComplete = !isMapInProgress)
                savedCopy = saved
                cache.save(saved, cacheKey)
            }
            .onFailure { error ->
                _state.value = if (shown == null) {
                    MatchReplayState.Failed(error.userMessage, error.canRetry)
                } else {
                    MatchReplayState.Loaded(shown, RefreshFailure(error))
                }
            }
    }
}
