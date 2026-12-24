package com.chefski.flank.data.store

import com.chefski.flank.data.model.V2TeamFixture
import com.chefski.flank.data.model.V3Image
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.data.facts.isUndecidedTeam
import com.chefski.flank.data.isSameName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class TeamScheduleState(
    /**
     * Light match details by match ID, for exact start times, live status and spotting matches
     * that have already finished.
     */
    val details: Map<String, V3MatchDetail> = emptyMap(),
    /** Matches whose detail couldn't be had; they make do with the schedule's own words. */
    val unavailable: Set<String> = emptySet(),
)

/**
 * The schedule carries no timezone or status, so some rows read them from the light match
 * detail (one vlr.gg request), which the repository caches.
 */
class TeamScheduleStore(private val repository: MatchDetailRepository) {
    private val _state = MutableStateFlow(TeamScheduleState())
    val state: StateFlow<TeamScheduleState> = _state.asStateFlow()

    suspend fun hydrate(fixture: V2TeamFixture) {
        val matchId = fixture.numericId ?: return
        if (fixture.matchId in state.value.details) return
        attempt { repository.detail(matchId, light = true) }
            .onSuccess { result ->
                _state.update { it.copy(details = it.details + (fixture.matchId to result.detail)) }
            }
            .onFailure {
                _state.update { it.copy(unavailable = it.unavailable + fixture.matchId) }
            }
    }
}

/** Finds the logo of a team whose list entry came without one. */
data class TeamLogoLookup(
    val team: V3TeamRef?,
    val matchId: Int?,
    val position: Int,
) {
    /**
     * Asks for the light match detail, which costs one vlr.gg request instead of up to 11.
     * The repository shares one request between everything that asks for a match.
     */
    suspend fun fetch(repository: MatchDetailRepository): V3Image? {
        // Undecided bracket slots have no logo anywhere, so looking for one is wasted work.
        if (matchId == null || matchId <= 0 || isUndecidedTeam(team?.name)) return null
        val teams = attempt { repository.detail(matchId, light = true).detail.teams }.getOrNull() ?: return null
        val sameTeam = teams.firstOrNull { candidate ->
            if (team?.id != null && candidate.id != null) team.id == candidate.id else candidate.name.isSameName(team?.name)
        }
        return (sameTeam ?: teams.getOrNull(position))?.image
    }
}
