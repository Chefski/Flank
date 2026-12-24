package com.chefski.flank.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chefski.flank.LocalGraph
import com.chefski.flank.data.api.VlrApiException
import com.chefski.flank.data.facts.ProfilePicture
import com.chefski.flank.data.model.V3Image
import com.chefski.flank.data.store.RankedTeamDirectory
import com.chefski.flank.design.DetailScreen
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.LogoMark
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.gutter
import com.chefski.flank.nav.Page
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal sealed interface TeamLookup {
    data object Looking : TeamLookup
    data class Found(val teamId: Int) : TeamLookup
    data object NotFound : TeamLookup
    data class Failed(val message: String, val retryable: Boolean) : TeamLookup
}

/** Finds the page of a team that came without its id. One that was found before is there at once. */
internal class RankedTeamModel(private val name: String, private val directory: RankedTeamDirectory) : ViewModel() {
    private val _state = MutableStateFlow(directory.cachedId(name)?.let(TeamLookup::Found) ?: TeamLookup.Looking)
    val state: StateFlow<TeamLookup> = _state.asStateFlow()

    init {
        if (state.value == TeamLookup.Looking) lookUp()
    }

    fun lookUp() {
        _state.value = TeamLookup.Looking
        viewModelScope.launch {
            _state.value = try {
                directory.resolveId(name)?.let(TeamLookup::Found) ?: TeamLookup.NotFound
            } catch (error: VlrApiException) {
                TeamLookup.Failed(error.message, error.isRetryable)
            }
        }
    }
}

/** A ranked team whose id has to be looked up first. */
@Composable
fun RankedTeamScreen(page: Page.RankedTeam) {
    val graph = LocalGraph.current
    val model = viewModel { RankedTeamModel(page.name, graph.rankedTeams) }
    val state by model.state.collectAsStateWithLifecycle()
    when (val lookup = state) {
        is TeamLookup.Found -> TeamScreen(Page.Team(lookup.teamId, page.name, page.logo))
        else -> TeamBeingFound(page, lookup, onRetry = model::lookUp)
    }
}

/** The top of the team's page, over why there is no more of it yet. */
@Composable
internal fun TeamBeingFound(page: Page.RankedTeam, lookup: TeamLookup, onRetry: () -> Unit) {
    val image = V3Image(url = ProfilePicture.real(page.logo))
    DetailScreen(page.name, picture = { LogoMark(image.preferred(Flank.colors.isDark), page.name, 28.dp) }) {
        item(key = "hero") { TeamHero(page.name, line = null, image, isLoading = lookup == TeamLookup.Looking) }
        item(key = "rest") {
            when (lookup) {
                TeamLookup.NotFound -> EmptyState(
                    Illustration.Magnifier,
                    "Team not found",
                    Modifier.gutter(),
                    message = "VLR.GG search has no team named ${page.name}.",
                    actionTitle = "Try again",
                    onAction = onRetry,
                )
                is TeamLookup.Failed -> FailureState("Team unavailable", lookup.message, lookup.retryable, Modifier.gutter(), onRetry)
                else -> SkeletonRows(modifier = Modifier.gutter())
            }
        }
    }
}
