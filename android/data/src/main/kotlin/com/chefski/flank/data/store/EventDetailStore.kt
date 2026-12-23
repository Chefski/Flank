package com.chefski.flank.data.store

import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.facts.TeamLogoDirectory
import com.chefski.flank.data.model.V3EventDetail
import com.chefski.flank.data.model.V3EventPlayerStats
import com.chefski.flank.data.model.V3Match
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class EventDetailState(
    val detail: V3EventDetail? = null,
    val detailState: ListLoadState = ListLoadState.Idle,
    /** Details for stages other than the one the overview came with, by slug. */
    val stageDetails: Map<String, V3EventDetail> = emptyMap(),
    val stageStates: Map<String, ListLoadState> = emptyMap(),
    val matches: List<V3Match> = emptyList(),
    val matchesState: ListLoadState = ListLoadState.Idle,
    val stats: List<V3EventPlayerStats> = emptyList(),
    val statsState: ListLoadState = ListLoadState.Idle,
) {
    /**
     * Logos from every team list loaded so far (event teams, prizes, groups), for match rows
     * that came without one.
     */
    val teamLogoDirectory: TeamLogoDirectory by lazy {
        TeamLogoDirectory(
            (listOfNotNull(detail) + stageDetails.values).flatMap { detail ->
                detail.teams.map { it.team } +
                    detail.prizes.mapNotNull { it.team } +
                    detail.groups.flatMap { it.teams }.map { it.team }
            },
        )
    }

    /** The slug of the stage the overview's groups and brackets belong to. */
    val defaultStageSlug: String?
        get() = detail?.activeStage?.slug ?: detail?.stages?.firstOrNull { it.active == true }?.slug
}

/**
 * Everything the event page shows. The overview loads first; matches and stats load the first
 * time their section opens, and other stages load when picked.
 */
class EventDetailStore(
    val eventId: Int,
    private val client: VlrApiClient,
    private val cache: ListCache,
) {
    private val _state = MutableStateFlow(EventDetailState())
    val state: StateFlow<EventDetailState> = _state.asStateFlow()

    private val detailCacheKey = "v3.events.$eventId.detail"
    private val matchesCacheKey = "v3.events.$eventId.matches"
    private val statsCacheKey = "v3.events.$eventId.stats"
    private val saved = Once()

    /** Shows the offline copy until something newer arrives. */
    suspend fun loadSaved() = saved.run {
        val detail = cache.load<V3EventDetail>(detailCacheKey)?.takeIf { it.id == eventId } ?: return@run
        _state.update { it.copy(detail = detail, detailState = ListLoadState.Loaded) }
    }

    suspend fun fetchDetail() {
        loadSaved()
        _state.update { if (it.detail == null) it.copy(detailState = ListLoadState.Loading) else it }
        attempt { client.fetchEventDetail(eventId) }
            .onSuccess { detail ->
                _state.update { it.copy(detail = detail, detailState = ListLoadState.Loaded) }
                cache.save(detail, detailCacheKey)
            }
            .onFailure { error ->
                _state.update {
                    it.copy(detailState = ListLoadState.afterFailure(error, hasContent = it.detail != null))
                }
            }
    }

    /** Loads a stage other than the default one, unless it's already on screen. */
    suspend fun fetchStage(slug: String, force: Boolean = false) {
        val before = state.value
        if (slug == before.defaultStageSlug || (!force && slug in before.stageDetails)) return
        if (slug !in before.stageDetails) {
            _state.update { it.copy(stageStates = it.stageStates + (slug to ListLoadState.Loading)) }
        }
        attempt { client.fetchEventDetail(eventId, stage = slug) }
            .onSuccess { detail ->
                _state.update {
                    it.copy(
                        stageDetails = it.stageDetails + (slug to detail),
                        stageStates = it.stageStates + (slug to ListLoadState.Loaded),
                    )
                }
            }
            .onFailure { error ->
                _state.update {
                    val failure = ListLoadState.afterFailure(error, hasContent = slug in it.stageDetails)
                    it.copy(stageStates = it.stageStates + (slug to failure))
                }
            }
    }

    suspend fun fetchMatches(force: Boolean = false) {
        if (!force && state.value.matchesState.isSettled) return
        if (state.value.matches.isEmpty()) {
            val saved = cache.load<List<V3Match>>(matchesCacheKey).orEmpty()
            _state.update {
                when {
                    it.matches.isNotEmpty() -> it
                    saved.isNotEmpty() -> it.copy(matches = saved)
                    else -> it.copy(matchesState = ListLoadState.Loading)
                }
            }
        }
        attempt { client.fetchEventMatches(eventId).distinctBy { it.id } }
            .onSuccess { matches ->
                _state.update { it.copy(matches = matches, matchesState = ListLoadState.of(matches)) }
                cache.save(matches, matchesCacheKey)
            }
            .onFailure { error ->
                _state.update {
                    it.copy(matchesState = ListLoadState.afterFailure(error, hasContent = it.matches.isNotEmpty()))
                }
            }
    }

    suspend fun fetchStats(force: Boolean = false) {
        if (!force && state.value.statsState.isSettled) return
        if (state.value.stats.isEmpty()) {
            val saved = cache.load<List<V3EventPlayerStats>>(statsCacheKey).orEmpty()
            _state.update {
                when {
                    it.stats.isNotEmpty() -> it
                    saved.isNotEmpty() -> it.copy(stats = saved)
                    else -> it.copy(statsState = ListLoadState.Loading)
                }
            }
        }
        attempt { client.fetchEventStats(eventId).distinctBy { it.id } }
            .onSuccess { stats ->
                _state.update { it.copy(stats = stats, statsState = ListLoadState.of(stats)) }
                cache.save(stats, statsCacheKey)
            }
            .onFailure { error ->
                _state.update {
                    it.copy(statsState = ListLoadState.afterFailure(error, hasContent = it.stats.isNotEmpty()))
                }
            }
    }

    private val ListLoadState.isSettled: Boolean get() = this == ListLoadState.Loaded || this == ListLoadState.Empty
}
