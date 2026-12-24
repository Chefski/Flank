package com.chefski.flank.data.store

import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.api.canRetry
import com.chefski.flank.data.api.userMessage
import com.chefski.flank.data.model.TeamProfileSection
import com.chefski.flank.data.model.V2PlayerProfile
import com.chefski.flank.data.model.V2ProfileMatch
import com.chefski.flank.data.model.V2TeamFixture
import com.chefski.flank.data.model.V2TeamGroupedRoster
import com.chefski.flank.data.model.V2TeamMapStat
import com.chefski.flank.data.model.V2TeamProfile
import com.chefski.flank.data.model.V2TeamTransaction
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A team's or player's page. Its two halves can fail apart from each other. */
sealed interface ProfileState<out Profile> {
    data object Idle : ProfileState<Nothing>
    data object Loading : ProfileState<Nothing>

    data class Loaded<Profile>(
        val profile: Profile?,
        val matches: List<V2ProfileMatch>,
        val profileIssue: String?,
        val matchIssue: String?,
    ) : ProfileState<Profile>

    data class Failed(val message: String, val retryable: Boolean) : ProfileState<Nothing>

    val isLoading: Boolean get() = this is Idle || this is Loading
    val profileOrNull: Profile? get() = (this as? Loaded)?.profile
}

/** What both kinds of profile have in common. */
abstract class ProfileStore<Profile : Any> internal constructor(
    private val fetchProfile: suspend () -> Profile?,
    private val fetchMatches: suspend () -> List<V2ProfileMatch>,
) {
    private val _state = MutableStateFlow<ProfileState<Profile>>(ProfileState.Idle)
    val state: StateFlow<ProfileState<Profile>> = _state.asStateFlow()

    /**
     * Loads the profile once; later calls (e.g. when the screen reappears) keep what is shown.
     *
     * @param forceRefresh Reloads in place and keeps loaded content if that fails.
     */
    suspend fun load(forceRefresh: Boolean = false) {
        val shown = state.value as? ProfileState.Loaded
        if (shown != null && !forceRefresh) return
        if (shown == null) _state.value = ProfileState.Loading

        val (profile, matches) = coroutineScope {
            val profile = async { attempt { fetchProfile() } }
            val matches = async { attempt { fetchMatches() } }
            profile.await() to matches.await()
        }
        val resolved = resolve(profile, matches)
        // A failed refresh keeps what is already on screen, and so does one of which half failed.
        _state.value = when {
            shown == null -> resolved
            resolved is ProfileState.Loaded -> resolved.filledFrom(shown)
            else -> return
        }
    }

    /** Takes the half that didn't load from what was [shown] before, if it had loaded then. */
    private fun ProfileState.Loaded<Profile>.filledFrom(shown: ProfileState.Loaded<Profile>) = copy(
        profile = profile ?: shown.profile,
        matches = if (matchIssue == null) matches else shown.matches,
        profileIssue = profileIssue.takeIf { shown.profile == null },
        matchIssue = matchIssue.takeIf { shown.matchIssue != null },
    )

    private fun resolve(profile: Result<Profile?>, matches: Result<List<V2ProfileMatch>>): ProfileState<Profile> {
        val profileError = profile.exceptionOrNull()
        val matchError = matches.exceptionOrNull()
        val value = profile.getOrNull()
        if (value == null && matchError != null) {
            return ProfileState.Failed(
                message = (profileError ?: matchError).userMessage,
                retryable = profileError?.canRetry == true || matchError.canRetry,
            )
        }
        return ProfileState.Loaded(
            profile = value,
            matches = matches.getOrDefault(emptyList()),
            profileIssue = profileError?.userMessage ?: "No profile details were returned.".takeIf { value == null },
            matchIssue = matchError?.userMessage,
        )
    }
}

class TeamProfileStore(val teamId: Int, client: VlrApiClient) : ProfileStore<V2TeamProfile>(
    fetchProfile = { client.fetchTeamProfile(teamId) },
    fetchMatches = { client.fetchTeamMatches(teamId) },
)

class PlayerProfileStore(val playerId: Int, client: VlrApiClient) : ProfileStore<V2PlayerProfile>(
    fetchProfile = { client.fetchPlayerProfile(playerId) },
    fetchMatches = { client.fetchPlayerMatches(playerId) },
)

enum class TeamMapStatsRange(val title: String) {
    AllTime("All time"),
    PastYear("Past year"),
    Past90Days("Last 90 days"),
    ;

    /** The `date_start` query value (`yyyy-MM-dd`), or null for the whole history. */
    fun dateStart(now: Instant, zone: ZoneId): String? {
        val today = now.atZone(zone).toLocalDate()
        return when (this) {
            AllTime -> null
            PastYear -> today.minusYears(1)
            Past90Days -> today.minusDays(90)
        }?.toString()
    }
}

sealed interface TeamSectionState<out Value> {
    data object Idle : TeamSectionState<Nothing>
    data object Loading : TeamSectionState<Nothing>
    data class Loaded<Value>(val value: Value) : TeamSectionState<Value>
    data class Failed(val message: String, val retryable: Boolean) : TeamSectionState<Nothing>

    val isLoaded: Boolean get() = this is Loaded
}

data class TeamSectionsState(
    val schedule: TeamSectionState<List<V2TeamFixture>> = TeamSectionState.Idle,
    val roster: TeamSectionState<V2TeamGroupedRoster?> = TeamSectionState.Idle,
    val transactions: TeamSectionState<List<V2TeamTransaction>> = TeamSectionState.Idle,
    val mapStats: Map<TeamMapStatsRange, TeamSectionState<List<V2TeamMapStat>>> = emptyMap(),
    val mapStatsRange: TeamMapStatsRange = TeamMapStatsRange.AllTime,
    /**
     * Why the last pull-to-refresh of a section failed while its content stayed on screen.
     * Cleared by the next successful load.
     */
    val refreshFailures: Map<TeamSectionKey, RefreshFailure> = emptyMap(),
) {
    /** The map stats of the chosen period. */
    val shownMapStats: TeamSectionState<List<V2TeamMapStat>>
        get() = mapStats[mapStatsRange] ?: TeamSectionState.Idle

    fun refreshFailure(section: TeamProfileSection): RefreshFailure? = refreshFailures[key(section)]

    /** Load a section again when this changes. */
    fun key(section: TeamProfileSection) =
        TeamSectionKey(section, mapStatsRange.takeIf { section == TeamProfileSection.Maps })
}

/** Names the content a section shows; Maps has one per period. */
data class TeamSectionKey(val section: TeamProfileSection, val range: TeamMapStatsRange?)

/**
 * The Schedule, Maps, Roster and Transfers sections of the team profile. Each one loads the
 * first time it is shown, since every request scrapes a vlr.gg page.
 *
 * @param scope Lives as long as the page. Switching sections mid-request doesn't throw the
 *   scrape away and leave the section stuck loading; the result lands when it arrives.
 */
class TeamSectionsStore(
    val teamId: Int,
    private val client: VlrApiClient,
    private val scope: CoroutineScope,
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val _state = MutableStateFlow(TeamSectionsState())
    val state: StateFlow<TeamSectionsState> = _state.asStateFlow()

    private val inFlight = HashSet<TeamSectionKey>()

    /** Changes the period of the map stats. Load [TeamProfileSection.Maps] afterwards. */
    fun setMapStatsRange(range: TeamMapStatsRange) = _state.update { it.copy(mapStatsRange = range) }

    /** Loads a section the first time it is shown; later calls keep what is on screen. */
    suspend fun load(section: TeamProfileSection) = load(section, forceRefresh = false)

    /** Reloads a section in place, keeping loaded content if the refresh fails. */
    suspend fun refresh(section: TeamProfileSection) = load(section, forceRefresh = true)

    private suspend fun load(section: TeamProfileSection, forceRefresh: Boolean) {
        val key = state.value.key(section)
        when (section) {
            TeamProfileSection.Overview -> return
            TeamProfileSection.Schedule ->
                run(key, forceRefresh, { schedule }, { copy(schedule = it) }) { client.fetchTeamSchedule(teamId) }
            TeamProfileSection.Maps -> {
                val range = key.range ?: return
                run(key, forceRefresh, { mapStats[range] }, { copy(mapStats = mapStats + (range to it)) }) {
                    client.fetchTeamMapStats(teamId, range.dateStart(clock.instant(), clock.zone))
                }
            }
            TeamProfileSection.Roster ->
                run(key, forceRefresh, { roster }, { copy(roster = it) }) { client.fetchTeamRoster(teamId) }
            TeamProfileSection.Transfers ->
                run(key, forceRefresh, { transactions }, { copy(transactions = it) }) {
                    client.fetchTeamTransactions(teamId)
                }
        }
    }

    private suspend fun <Value> run(
        key: TeamSectionKey,
        forceRefresh: Boolean,
        read: TeamSectionsState.() -> TeamSectionState<Value>?,
        write: TeamSectionsState.(TeamSectionState<Value>) -> TeamSectionsState,
        operation: suspend () -> Value,
    ) {
        val hasContent = state.value.read()?.isLoaded == true
        if (hasContent && !forceRefresh) return
        if (!synchronized(inFlight) { inFlight.add(key) }) return
        if (!hasContent) _state.update { it.write(TeamSectionState.Loading) }

        scope.launch {
            try {
                attempt { operation() }
                    .onSuccess { value ->
                        _state.update {
                            it.write(TeamSectionState.Loaded(value)).copy(refreshFailures = it.refreshFailures - key)
                        }
                    }
                    .onFailure { error ->
                        _state.update {
                            // A failed refresh keeps the section that is on screen, with a notice.
                            if (hasContent) {
                                it.copy(refreshFailures = it.refreshFailures + (key to RefreshFailure(error)))
                            } else {
                                it.write(TeamSectionState.Failed(error.userMessage, error.canRetry))
                            }
                        }
                    }
            } finally {
                synchronized(inFlight) { inFlight.remove(key) }
            }
        }.join()
    }
}
