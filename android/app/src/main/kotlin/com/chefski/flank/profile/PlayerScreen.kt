package com.chefski.flank.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chefski.flank.AppGraph
import com.chefski.flank.LocalGraph
import com.chefski.flank.R
import com.chefski.flank.data.facts.AgentNames
import com.chefski.flank.data.facts.FlankNumbers
import com.chefski.flank.data.facts.ProfilePicture
import com.chefski.flank.data.facts.RecentForm
import com.chefski.flank.data.facts.countryName
import com.chefski.flank.data.model.V2PlayerProfile
import com.chefski.flank.data.model.V2ProfileMatch
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.prefs.SpoilerState
import com.chefski.flank.data.store.PlayerProfileStore
import com.chefski.flank.data.store.ProfileState
import com.chefski.flank.design.CircleIconButton
import com.chefski.flank.design.DetailScreen
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LogoMark
import com.chefski.flank.design.Notice
import com.chefski.flank.design.PersonMark
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.SkeletonTiles
import com.chefski.flank.design.Space
import com.chefski.flank.design.StatGrid
import com.chefski.flank.design.StatTile
import com.chefski.flank.design.gutter
import com.chefski.flank.nav.Page
import com.chefski.flank.platform.openWebPage
import java.util.Locale
import kotlinx.coroutines.launch

/** What a player's page keeps while it is open, also while it is behind another page. */
internal class PlayerModel(playerId: Int, graph: AppGraph) : ViewModel() {
    val profile = PlayerProfileStore(playerId, graph.api)
    val reveals = ProfileReveals()
}

/** One player: who they are, what they play, and how it has been going. */
@Composable
fun PlayerScreen(page: Page.Player) {
    val graph = LocalGraph.current
    val model = viewModel { PlayerModel(page.playerId, graph) }
    val state by model.profile.state.collectAsStateWithLifecycle()
    val spoilers by graph.spoilers.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(model) { model.profile.load() }
    PlayerProfile(
        page, state, spoilers, model.reveals,
        onRefresh = { model.profile.load(forceRefresh = true) },
        onRetry = { scope.launch { model.profile.load() } },
    )
}

/** A player's page as far as it has loaded. */
@Composable
internal fun PlayerProfile(
    page: Page.Player,
    state: ProfileState<V2PlayerProfile>,
    spoilers: SpoilerState,
    reveals: ProfileReveals,
    onRefresh: suspend () -> Unit,
    onRetry: () -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalDateReading.current.locale
    val list = rememberLazyListState()
    val expansion = rememberExpansion(list)
    val profile = state.profileOrNull
    val name = profile?.name.nilIfBlank() ?: page.name

    DetailScreen(
        name,
        state = list,
        onRefresh = onRefresh,
        picture = { Photo(profile, name, state.isLoading, 28.dp) },
        trailing = {
            CircleIconButton(R.drawable.ic_open, "View player on VLR.GG") { context.openWebPage("/player/${page.playerId}") }
        },
    ) {
        item(key = "hero") {
            val line = listOfNotNull(profile?.currentTeam?.name.nilIfBlank(), countryName(profile?.country, locale)).joinToString(" · ")
            ProfileHero(name, line.nilIfBlank(), state.isLoading) { Photo(profile, name, state.isLoading, 104.dp) }
        }
        when (state) {
            ProfileState.Idle, ProfileState.Loading -> part("loading", Modifier.gutter()) {
                Column(verticalArrangement = Arrangement.spacedBy(Space.section)) {
                    SkeletonTiles(3)
                    SkeletonRows()
                }
            }
            is ProfileState.Failed -> item(key = "failure") {
                FailureState("Player unavailable", state.message, state.retryable, Modifier.gutter(), onRetry)
            }
            is ProfileState.Loaded -> sections(state, spoilers, reveals, expansion, locale)
        }
    }
}

@Composable
private fun Photo(profile: V2PlayerProfile?, name: String, isLoading: Boolean, size: Dp) {
    if (isLoading) {
        // Not the initial, which would flash before every photo.
        Box(Modifier.size(size).background(Flank.colors.surface, CircleShape))
    } else {
        PersonMark(ProfilePicture.real(profile?.avatar), name, size = size)
    }
}

private fun LazyListScope.sections(
    state: ProfileState.Loaded<V2PlayerProfile>,
    spoilers: SpoilerState,
    reveals: ProfileReveals,
    expansion: Expansion,
    locale: Locale,
) {
    val gaps = SectionGaps()
    val profile = state.profile
    state.profileIssue?.let { issue ->
        part("profile issue", Modifier.gutter().padding(top = gaps.next())) { Notice("Player details unavailable", detail = issue) }
    }
    state.matchIssue?.let { issue ->
        part("match issue", Modifier.gutter().padding(top = gaps.next())) { Notice("Recent matches unavailable", detail = issue) }
    }
    val numbers = headline(profile, state.matches, spoilers, reveals, locale)
    if (numbers.isNotEmpty()) {
        part("numbers", Modifier.gutter().padding(top = gaps.next())) { StatGrid { for ((label, value) in numbers) StatTile(value, label) } }
    }
    if (profile != null) part("agents", Modifier.gutter().padding(top = gaps.next())) { PlayerAgents(profile.agentStats) }
    if (state.matchIssue == null) recentMatches(state.matches, spoilers, reveals, expansion, gaps.next())
    if (profile == null) return
    part("events", Modifier.gutter().padding(top = gaps.next())) { EventResults(profile.eventPlacements, spoilers, reveals) }
    val pastTeams = PastTeam.of(profile)
    if (pastTeams.isNotEmpty()) part("past teams", Modifier.gutter().padding(top = gaps.next())) { PastTeams(pastTeams) }
    val facts = knownFacts(
        "Name" to profile.realName,
        "Country" to countryName(profile.country, locale),
        "Team" to profile.currentTeam?.name,
        "On the team" to profile.currentTeam?.joined?.replaceFirstChar(Char::uppercase),
        "Prize money" to profile.totalWinnings,
    )
    if (facts.isNotEmpty()) part("about", Modifier.gutter().padding(top = gaps.next())) { ProfileFacts(facts) }
}

/**
 * VLR.GG has no overall number for a player here, so these are the three things the page does
 * know for sure.
 */
private fun headline(
    profile: V2PlayerProfile?,
    matches: List<V2ProfileMatch>,
    spoilers: SpoilerState,
    reveals: ProfileReveals,
    locale: Locale,
): List<Pair<String, String>> {
    // The last few results in one number, so hidden along with them.
    val form = if (reveals.matches.hidesAny(matches.take(10), spoilers)) null else RecentForm.of(matches)
    return listOfNotNull(
        profile?.agentStats?.firstOrNull()?.agent.nilIfBlank()?.let { "Top agent" to AgentNames.displayName(it) },
        form?.let { "Last ${it.matches}" to it.record },
        profile?.totalWinnings.nilIfBlank()?.let { "Prize money" to FlankNumbers.shortMoney(it, locale) },
    )
}

// MARK: Past teams

@Composable
private fun PastTeams(teams: List<PastTeam>) {
    Column {
        SectionTitle("Past teams", Modifier.padding(bottom = 4.dp))
        for (team in teams) {
            ListRow(team.name, subtitle = team.details, leading = { LogoMark(team.logo, team.name, ListRowMetrics.visual) })
        }
    }
}
