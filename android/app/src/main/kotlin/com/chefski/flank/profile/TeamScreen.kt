package com.chefski.flank.profile

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chefski.flank.AppGraph
import com.chefski.flank.LocalGraph
import com.chefski.flank.R
import com.chefski.flank.data.api.preferredLogo
import com.chefski.flank.data.facts.FlankNumbers
import com.chefski.flank.data.facts.ProfilePicture
import com.chefski.flank.data.facts.image
import com.chefski.flank.data.facts.summary
import com.chefski.flank.data.model.TeamProfileSection
import com.chefski.flank.data.model.V2TeamFixture
import com.chefski.flank.data.model.V2TeamProfile
import com.chefski.flank.data.model.V2TeamRating
import com.chefski.flank.data.model.V2TeamRosterMember
import com.chefski.flank.data.model.V3Image
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.prefs.SpoilerState
import com.chefski.flank.data.store.ProfileState
import com.chefski.flank.data.store.TeamMapStatsRange
import com.chefski.flank.data.store.TeamProfileStore
import com.chefski.flank.data.store.TeamScheduleState
import com.chefski.flank.data.store.TeamScheduleStore
import com.chefski.flank.data.store.TeamSectionsState
import com.chefski.flank.data.store.TeamSectionsStore
import com.chefski.flank.design.ChipPicker
import com.chefski.flank.design.CircleIconButton
import com.chefski.flank.design.DetailScreen
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LogoMark
import com.chefski.flank.design.MatchCardColor
import com.chefski.flank.design.Notice
import com.chefski.flank.design.PersonMark
import com.chefski.flank.design.Press
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.SkeletonTiles
import com.chefski.flank.design.StatGrid
import com.chefski.flank.design.StatTile
import com.chefski.flank.design.Type
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pinnedHeader
import com.chefski.flank.design.rememberLogoAnalysis
import com.chefski.flank.design.rememberSwitchCourse
import com.chefski.flank.design.semibold
import com.chefski.flank.design.slidesIn
import com.chefski.flank.nav.Page
import com.chefski.flank.platform.openWebPage
import com.chefski.flank.settings.FavoriteTeamButton
import kotlinx.coroutines.launch

/** What a team's page keeps while it is open, also while it is behind another page. */
internal class TeamModel(teamId: Int, graph: AppGraph) : ViewModel() {
    val profile = TeamProfileStore(teamId, graph.api)
    val sections = TeamSectionsStore(teamId, graph.api, viewModelScope)
    val schedule = TeamScheduleStore(graph.matchDetails)
    val reveals = ProfileReveals()

    /** Without a profile there are no sections to see, so that comes first. */
    suspend fun refresh(section: TeamProfileSection) {
        val showsProfile = section == TeamProfileSection.Overview || profile.state.value is ProfileState.Failed
        if (showsProfile) profile.load(forceRefresh = true) else sections.refresh(section)
    }
}

/** One team: who they are, how they do, what they play next and who plays for them. */
@Composable
fun TeamScreen(page: Page.Team) {
    val graph = LocalGraph.current
    val model = viewModel { TeamModel(page.teamId, graph) }
    val state by model.profile.state.collectAsStateWithLifecycle()
    val sections by model.sections.state.collectAsStateWithLifecycle()
    val schedule by model.schedule.state.collectAsStateWithLifecycle()
    val spoilers by graph.spoilers.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var section by rememberSaveable { mutableStateOf(TeamProfileSection.Overview) }

    LaunchedEffect(model) { model.profile.load() }
    // Each section costs a request, so it waits until someone wants to see it.
    LaunchedEffect(model, sections.key(section)) { model.sections.load(section) }

    val profile = state.profileOrNull
    LaunchedEffect(profile) {
        if (profile != null) graph.favorites.refreshDetails(page.teamId, profile.name, page.savedLogo(profile))
    }

    TeamProfile(
        page, state, sections, schedule, spoilers, model.reveals, section,
        onSection = { section = it },
        onRange = model.sections::setMapStatsRange,
        onRefresh = { model.refresh(section) },
        onRetry = { scope.launch { model.refresh(section) } },
        onHydrate = model.schedule::hydrate,
    )
}

/** The logo saved with a favourite: the one for dark surfaces, as match cards are. */
private fun Page.Team.savedLogo(profile: V2TeamProfile?): String? =
    preferredLogo(profile?.logo ?: logo, profile?.logoLight, profile?.logoDark, isDark = true)

/** Without VLR.GG's generic logo. Until the page has loaded, it is the one it was opened with. */
private fun Page.Team.image(profile: V2TeamProfile?): V3Image =
    profile?.image?.takeIf { it.preferred(isDark = false) != null } ?: V3Image(url = ProfilePicture.real(logo))

/**
 * A team's page as far as it has loaded.
 *
 * @param onHydrate Reads what the schedule leaves out of a match.
 */
@Composable
internal fun TeamProfile(
    page: Page.Team,
    state: ProfileState<V2TeamProfile>,
    sections: TeamSectionsState,
    schedule: TeamScheduleState,
    spoilers: SpoilerState,
    reveals: ProfileReveals,
    section: TeamProfileSection,
    onSection: (TeamProfileSection) -> Unit,
    onRange: (TeamMapStatsRange) -> Unit,
    onRefresh: suspend () -> Unit,
    onRetry: () -> Unit,
    onHydrate: suspend (V2TeamFixture) -> Unit,
) {
    val context = LocalContext.current
    val list = rememberLazyListState()
    val course = rememberSwitchCourse(section, TeamProfileSection.entries)
    val matchesExpansion = rememberExpansion(list)
    val transfersExpansion = rememberExpansion(list)
    val profile = state.profileOrNull
    val name = profile?.name.nilIfBlank() ?: page.name
    val image = page.image(profile)
    val accent = rememberTeamColor(image)

    DetailScreen(
        name,
        state = list,
        resetKey = section,
        onRefresh = onRefresh,
        picture = { LogoMark(image.preferred(Flank.colors.isDark), name, 28.dp) },
        trailing = {
            FavoriteTeamButton(page.teamId, name, page.savedLogo(profile))
            CircleIconButton(R.drawable.ic_open, "View team on VLR.GG") { context.openWebPage("/team/${page.teamId}") }
        },
    ) {
        item(key = "hero") { TeamHero(name, profile?.summary, image, state.isLoading) }
        if (state is ProfileState.Failed) {
            item(key = "failure") {
                FailureState("Team unavailable", state.message, state.retryable, Modifier.gutter(), onRetry)
            }
            return@DetailScreen
        }
        item(key = "numbers") { TeamNumbers(profile?.rating, state.isLoading) }
        pinnedHeader {
            ChipPicker(
                "Team profile section", TeamProfileSection.entries, section, onSection, Modifier.padding(top = 6.dp, bottom = 2.dp),
            ) { Text(it.title) }
        }
        val moving = Modifier.slidesIn(course)
        refreshNotice(section, sections.refreshFailure(section), moving)
        when (section) {
            TeamProfileSection.Overview -> overview(state, spoilers, reveals, matchesExpansion, moving)
            TeamProfileSection.Schedule -> teamSchedule(sections.schedule, schedule, name, moving, onRetry, onHydrate)
            TeamProfileSection.Maps -> teamMaps(sections.shownMapStats, sections.mapStatsRange, accent, moving, onRange, onRetry)
            TeamProfileSection.Roster -> teamRoster(sections.roster, moving, onRetry)
            TeamProfileSection.Transfers -> teamTransfers(sections.transactions, transfersExpansion, moving, onRetry)
        }
    }
}

/** The team's own colour, or ink when its logo is black and white. */
@Composable
private fun rememberTeamColor(image: V3Image): Color =
    MatchCardColor.fill(rememberLogoAnalysis(image.preferred(isDark = true))?.colors) ?: Flank.colors.ink

// MARK: Top of the page

@Composable
internal fun TeamHero(name: String, line: String?, image: V3Image, isLoading: Boolean) {
    ProfileHero(name, line, isLoading) { LogoMark(image.preferred(Flank.colors.isDark), name, 96.dp) }
}

@Composable
private fun TeamNumbers(rating: V2TeamRating?, isLoading: Boolean) {
    val locale = LocalDateReading.current.locale
    val modifier = Modifier.gutter().padding(bottom = 14.dp)
    if (isLoading) {
        SkeletonTiles(3, modifier)
    } else if (rating != null && rating.hasNumbers) {
        StatGrid(modifier) {
            rating.record?.let { StatTile(it, "Record") }
            rating.winRate?.let { StatTile(FlankNumbers.percent(it, locale), "Win rate") }
            rating.rating.nilIfBlank()?.let { StatTile(it, "Rating") }
        }
    }
}

// MARK: Overview

private fun LazyListScope.overview(
    state: ProfileState<V2TeamProfile>,
    spoilers: SpoilerState,
    reveals: ProfileReveals,
    expansion: Expansion,
    modifier: Modifier,
) {
    if (state !is ProfileState.Loaded) {
        part("overview loading", modifier.gutter().padding(top = SectionTop), holdsPage = true) { SkeletonRows() }
        return
    }
    val gaps = SectionGaps(first = SectionTop)
    val profile = state.profile
    state.profileIssue?.let { issue ->
        part("profile issue", modifier.gutter().padding(top = gaps.next())) { Notice("Team details unavailable", detail = issue) }
    }
    state.matchIssue?.let { issue ->
        part("match issue", modifier.gutter().padding(top = gaps.next())) { Notice("Recent matches unavailable", detail = issue) }
    }
    if (profile != null) {
        part("players", modifier.padding(top = gaps.next())) { Lineup(profile.roster) }
    }
    if (state.matchIssue == null) recentMatches(state.matches, spoilers, reveals, expansion, gaps.next(), modifier)
    if (profile == null) return
    part("events", modifier.gutter().padding(top = gaps.next())) { EventResults(profile.eventPlacements, spoilers, reveals) }
    val facts = knownFacts(
        "Short name" to profile.tag,
        "Peak rating" to profile.rating?.peakRating,
        "Prize money" to profile.totalWinnings,
    )
    if (facts.isNotEmpty()) part("about", modifier.gutter().padding(top = gaps.next())) { ProfileFacts(facts) }
}

/** The team's players as a row of faces. Coaches and everyone else are on Roster. */
@Composable
private fun Lineup(members: List<V2TeamRosterMember>) {
    val players = members.filterNot { it.isStaffMember }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionTitle("Players", Modifier.gutter())
        if (players.isEmpty()) {
            Column(Modifier.gutter()) { NothingListed("No players listed.") }
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()).gutter(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (player in players) Face(player)
            }
        }
    }
}

@Composable
private fun Face(player: V2TeamRosterMember) {
    val width = 76.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Column(
        Modifier
            .width(width)
            .opensPlayer(player.numericId, player.alias, Press.Card)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PersonMark(ProfilePicture.real(player.avatar), player.alias, size = 72.dp)
        Text(
            player.alias,
            style = Type.subheadline.semibold,
            color = Flank.colors.ink,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(12.sp, Type.subheadline.fontSize),
        )
    }
}
