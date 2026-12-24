package com.chefski.flank.data.store

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A match to open from outside the app's own lists, such as a tapped reminder. */
data class MatchRoute(
    val matchId: Int,
    /** Tells repeat requests for one match apart, so each brings it back on screen. */
    private val requestId: Long,
)

/** Opens matches on the Matches tab from anywhere, including before the UI exists. */
class MatchRouter {
    private val requests = AtomicLong()
    private val _pending = MutableStateFlow<MatchRoute?>(null)

    /** Kept until the UI takes it, so a tap that launches the app isn't lost. */
    val pending: StateFlow<MatchRoute?> = _pending.asStateFlow()

    fun open(matchId: Int) {
        _pending.value = MatchRoute(matchId, requests.incrementAndGet())
    }

    fun take(): MatchRoute? = _pending.change { null to it }
}
