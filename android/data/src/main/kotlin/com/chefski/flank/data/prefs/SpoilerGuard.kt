package com.chefski.flank.data.prefs

import com.chefski.flank.data.facts.MatchFacts
import com.chefski.flank.data.model.V3MatchStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What may be shown right now. */
data class SpoilerState(
    val isOn: Boolean = false,
    /** Matches whose result has been asked for, oldest first. */
    val revealedMatches: List<Int> = emptyList(),
    /**
     * Counts how often it was turned on, so what a page showed before that is hidden again.
     */
    val session: Int = 0,
) {
    private val revealed = revealedMatches.toHashSet()

    /** Whether to hide what happened in a match. One that hasn't started has nothing to hide. */
    fun hidesResult(matchId: Int?, status: V3MatchStatus = V3MatchStatus.Completed): Boolean =
        isOn && status != V3MatchStatus.Scheduled && (matchId == null || matchId !in revealed)

    /** [facts] as they may be shown: without the result while it is hidden. */
    fun facts(facts: MatchFacts): MatchFacts =
        if (hidesResult(facts.matchId, facts.status)) facts.withoutResult else facts
}

/**
 * Keeps results hidden until someone asks for them, and remembers which matches they already
 * asked about.
 *
 * The UI doesn't hide scores itself: it shows [MatchFacts] from [SpoilerState.facts], which
 * have no result left in them to give away.
 *
 * @param onChange Gets the state at launch and after every change.
 */
class SpoilerGuard(
    private val store: KeyValueStore,
    private val onChange: (SpoilerState) -> Unit = {},
) {
    private val _state = MutableStateFlow(
        SpoilerState(
            isOn = store.getBoolean(SpoilerSetting.KEY) ?: false,
            revealedMatches = store.getList(SpoilerSetting.REVEALED_KEY),
        ),
    )
    val state: StateFlow<SpoilerState> = _state.asStateFlow()

    init {
        // Notifications hide the score until they know the setting, so say that it is off.
        if (store.getBoolean(SpoilerSetting.KEY) == null) store.putBoolean(SpoilerSetting.KEY, false)
        onChange(state.value)
    }

    /** Turning it on starts over: everything is hidden, including what was revealed before. */
    @Synchronized
    fun setOn(isOn: Boolean) {
        val before = state.value
        if (isOn == before.isOn) return
        if (isOn) {
            // The matches first, so nobody reads "on" along with those from the time before.
            store.putList(SpoilerSetting.REVEALED_KEY, emptyList<Int>())
            _state.value = SpoilerState(isOn = true, session = before.session + 1)
        } else {
            _state.value = before.copy(isOn = false)
        }
        store.putBoolean(SpoilerSetting.KEY, isOn)
        onChange(state.value)
    }

    @Synchronized
    fun reveal(matchId: Int) {
        val before = state.value
        if (matchId in before.revealedMatches) return
        val revealed = (before.revealedMatches + matchId).takeLast(REVEALED_LIMIT)
        store.putList(SpoilerSetting.REVEALED_KEY, revealed)
        _state.value = before.copy(revealedMatches = revealed)
        onChange(state.value)
    }

    companion object {
        /** Enough for months of matches without the list growing forever. */
        const val REVEALED_LIMIT = 500
    }
}

/** Reads the setting without a [SpoilerGuard], for notifications and widgets. */
object SpoilerSetting {
    const val KEY = "spoilerFree.enabled"

    /** The matches whose result was asked for. */
    const val REVEALED_KEY = "spoilerFree.revealedMatches"

    /** What widgets go by: they hide every score or none. */
    fun isOn(store: KeyValueStore): Boolean = store.getBoolean(KEY) ?: false

    /**
     * Whether a followed match keeps its score to itself. Someone who asked for its result in
     * the app sees it here too. Hidden when the setting can't be read, as a score that is
     * missing can be looked up but one that was seen can't be forgotten.
     */
    fun hidesScore(matchId: Int, store: KeyValueStore?): Boolean {
        val isOn = store?.getBoolean(KEY) ?: return true
        return isOn && matchId !in store.getList<Int>(REVEALED_KEY)
    }
}
