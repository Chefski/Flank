package com.chefski.flank.data.store

import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.facts.ProfilePicture
import com.chefski.flank.data.model.V2TeamRosterMember
import com.chefski.flank.data.model.V3PlayerRef
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlayerPhotosState(
    private val urls: Map<Int, String> = emptyMap(),
    /** The teams asked for, and whether that worked. */
    internal val teams: Map<Int, Boolean> = emptyMap(),
) {
    /** Null for a player without a photo, or who isn't on their team's roster. */
    fun url(player: V3PlayerRef): String? = player.id?.let(urls::get)

    /** Whether the team's photos may still come, so initials don't flash before them. */
    fun isPending(teamId: Int?): Boolean = teamId != null && teamId !in teams

    internal fun adding(teamId: Int, roster: List<V2TeamRosterMember>?): PlayerPhotosState {
        val photos = roster.orEmpty().mapNotNull { member ->
            val url = ProfilePicture.real(member.avatar)
            member.numericId?.let { id -> url?.let { id to it } }
        }
        return PlayerPhotosState(urls + photos, teams + (teamId to (roster != null)))
    }
}

/**
 * The line-up's photos. Match pages have none, so they come from the two teams' rosters: one
 * request per team, and only once the line-up is on screen.
 */
class PlayerPhotosStore(
    private val loader: suspend (teamId: Int) -> List<V2TeamRosterMember>,
) {
    constructor(client: VlrApiClient) : this({ client.fetchTeamProfile(it)?.roster.orEmpty() })

    private val _state = MutableStateFlow(PlayerPhotosState())
    val state: StateFlow<PlayerPhotosState> = _state.asStateFlow()

    /** Loads each team once. One that failed is tried again on the next call. */
    suspend fun load(teamIds: List<Int>) = coroutineScope {
        for (id in teamIds.toSet()) {
            if (state.value.teams[id] == true) continue
            launch {
                val roster = attempt { loader(id) }.getOrNull()
                _state.update { it.adding(id, roster) }
            }
        }
    }
}
