package com.chefski.flank.events

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chefski.flank.AppGraph
import com.chefski.flank.LocalGraph
import com.chefski.flank.R
import com.chefski.flank.data.facts.EventStanding
import com.chefski.flank.data.facts.EventStatSort
import com.chefski.flank.data.facts.PageReveal
import com.chefski.flank.data.model.V3EventPlayerStats
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.store.EventDetailState
import com.chefski.flank.data.store.EventDetailStore
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.design.ChipPicker
import com.chefski.flank.design.CircleIconButton
import com.chefski.flank.design.DetailScreen
import com.chefski.flank.design.EventMark
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.ItemTray
import com.chefski.flank.design.SavedDataNotice
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.SwitchCourse
import com.chefski.flank.design.gutter
import com.chefski.flank.design.holdsPage
import com.chefski.flank.design.pinnedHeader
import com.chefski.flank.design.rememberSwitchCourse
import com.chefski.flank.design.slidesIn
import com.chefski.flank.match.LocalHidesEventName
import com.chefski.flank.match.LocalTeamLogos
import com.chefski.flank.nav.Page
import com.chefski.flank.platform.openOutside
import com.chefski.flank.platform.openWebPage
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** What the event page keeps while it is open, also while it is behind another page. */
class EventModel(eventId: Int, graph: AppGraph) : ViewModel() {
    private val store = EventDetailStore(eventId, graph.api, graph.cache)
    val state = store.state

    /** For placements, standings and brackets. */
    val reveal = mutableStateOf(PageReveal())

    suspend fun load() = store.fetchDetail()

    /** Loads what a section needs, unless it is there already. */
    suspend fun open(section: EventSection) {
        when (section) {
            // The overview leads with the event's live and next matches.
            EventSection.Overview, EventSection.Matches -> store.fetchMatches()
            EventSection.Stats -> store.fetchStats()
            EventSection.Stages -> {}
        }
    }

    suspend fun openStage(slug: String) = store.fetchStage(slug)

    suspend fun refresh(section: EventSection, stage: String?) = coroutineScope {
        launch { store.fetchDetail() }
        when (section) {
            EventSection.Overview, EventSection.Matches -> store.fetchMatches(force = true)
            EventSection.Stats -> store.fetchStats(force = true)
            EventSection.Stages -> if (stage != null) store.fetchStage(stage, force = true)
        }
    }
}

enum class EventSection(val title: String) {
    Overview("Overview"),
    Stages("Stages"),
    Matches("Matches"),
    Stats("Stats"),
}

/** One event: what it is, then its overview, stages, matches and player stats. */
@Composable
fun EventScreen(page: Page.Event) {
    val graph = LocalGraph.current
    val model = viewModel { EventModel(page.eventId, graph) }
    val state by model.state.collectAsStateWithLifecycle()
    val spoilers by graph.spoilers.state.collectAsStateWithLifecycle()
    var reveal by model.reveal
    var section by rememberSaveable { mutableStateOf(EventSection.Overview) }
    // Null is the stage the overview came with.
    var stage by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(model) { model.load() }
    LaunchedEffect(model, section) { model.open(section) }
    LaunchedEffect(model, stage) { stage?.let { model.openStage(it) } }

    EventPage(
        page,
        state,
        section,
        onSection = { section = it },
        stage,
        onStage = { stage = it },
        hidesResults = reveal.hidesResults(spoilers),
        onShowResults = { reveal = reveal.shown(spoilers) },
        onRefresh = { model.refresh(section, stage) },
    )
}

/**
 * @param stage The slug of a stage other than the one the overview came with.
 * @param hidesResults Whether to leave out who came where until [onShowResults] was asked for.
 */
@Composable
internal fun EventPage(
    page: Page.Event,
    state: EventDetailState,
    section: EventSection,
    onSection: (EventSection) -> Unit,
    stage: String?,
    onStage: (String?) -> Unit,
    hidesResults: Boolean,
    onShowResults: () -> Unit,
    onRefresh: suspend () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val detail = state.detail
    val logo = detail?.image?.preferred(Flank.colors.isDark) ?: page.logo
    val course = rememberSwitchCourse(section, EventSection.entries)
    var filter by rememberSaveable { mutableStateOf(EventMatchFilter.Upcoming) }
    var sort by rememberSaveable { mutableStateOf(EventStatSort.Rating) }
    var tray by remember { mutableStateOf<EventTray?>(null) }

    val shownStage = shownStage(state, stage)
    val stageBoard = rememberStageBoard(shownStage)
    val matches = rememberEventMatchList(state.matches, filter)
    val filterCourse = rememberSwitchCourse(filter, EventMatchFilter.entries)
    val players = remember(state.stats, sort) { sort.sorted(state.stats) }
    // An event that is over has nothing left to put in a calendar.
    val calendar = detail?.calendar?.google?.takeIf { state.matches.any { it.status != V3MatchStatus.Completed } }
    val retry: () -> Unit = { scope.launch { onRefresh() } }

    CompositionLocalProvider(
        // Match rows take missing logos from the event's own team lists before asking the API
        // for each match.
        LocalTeamLogos provides state.teamLogoDirectory,
        LocalHidesEventName provides true,
    ) {
        DetailScreen(
            title = detail?.name ?: page.name,
            resetKey = listOf(section, stage, filter),
            onRefresh = onRefresh,
            picture = { EventMark(logo, size = 28.dp) },
            trailing = {
                if (calendar != null) {
                    CircleIconButton(R.drawable.ic_calendar_add, "Add to calendar") { context.openOutside(calendar) }
                }
                CircleIconButton(R.drawable.ic_open, "View on VLR.GG") {
                    context.openWebPage(detail?.url ?: "/event/${page.eventId}")
                }
            },
        ) {
            item(key = "header") { EventHeader(detail?.name ?: page.name, logo, detail, isLoading = state.detailState.isFirstLoad) }
            pinnedHeader {
                ChipPicker("Event section", EventSection.entries, section, onSection, Modifier.padding(top = 6.dp, bottom = 2.dp)) {
                    Text(it.title)
                }
            }
            when (section) {
                EventSection.Overview -> if (detail == null) {
                    noDetail(section, state.detailState, course, retry)
                } else {
                    savedNotice("event details", state.detailState, course)
                    item(key = section.name, contentType = "section") {
                        EventOverview(
                            detail,
                            state.matches,
                            isLoadingMatches = state.matchesState.isFirstLoad,
                            hidesTeams = hidesResults,
                            onShowTeams = onShowResults,
                            onAllMatches = { onSection(EventSection.Matches) },
                            onQualification = { tray = EventTray.Qualification },
                            modifier = Modifier.padding(top = SectionTop).slidesIn(course).holdsPage(),
                        )
                    }
                }
                EventSection.Stages -> if (detail == null) {
                    noDetail(section, state.detailState, course, retry)
                } else {
                    savedNotice(if (shownStage.isDefault) "event details" else "stage details", shownStage.state, course)
                    if (detail.stages.count { it.slug != null } > 1) {
                        item(key = "stage") {
                            StageButton(shownStage.stage, Modifier.slidesIn(course).gutter().padding(top = 10.dp)) {
                                tray = EventTray.Stage
                            }
                        }
                    }
                    stageContent(
                        shownStage,
                        stageBoard,
                        course,
                        hidesResults,
                        onShowResults,
                        onStanding = { tray = EventTray.Standing(it) },
                        retry,
                    )
                }
                EventSection.Matches -> {
                    savedNotice("matches", state.matchesState, course)
                    matchesContent(matches, state.matchesState, filter, { filter = it }, course, filterCourse, retry)
                }
                EventSection.Stats -> {
                    savedNotice("stats", state.statsState, course)
                    statsContent(
                        players,
                        state.statsState,
                        sort,
                        course,
                        onSort = { tray = EventTray.StatSort },
                        onPlayer = { tray = EventTray.Player(it) },
                        retry,
                    )
                }
            }
        }

        ItemTray(tray, { it.title }, { tray = null }) { shown ->
            when (shown) {
                EventTray.Stage -> StageOptions(detail?.stages.orEmpty(), shownStage.slug) { slug ->
                    onStage(slug.takeUnless { it == state.defaultStageSlug })
                    tray = null
                }
                EventTray.StatSort -> SortOptions(sort) {
                    sort = it
                    tray = null
                }
                EventTray.Qualification -> QualificationList(detail?.teams.orEmpty())
                is EventTray.Standing -> StandingFacts(shown.standing)
                is EventTray.Player -> PlayerFacts(shown.stats)
            }
        }
    }
}

// MARK: Trays

/** What the event page can show in a tray. */
private sealed interface EventTray {
    val title: String

    data object Stage : EventTray {
        override val title get() = "Stage"
    }

    data object StatSort : EventTray {
        override val title get() = "Sort by"
    }

    data object Qualification : EventTray {
        override val title get() = "How they qualified"
    }

    data class Standing(val standing: EventStanding) : EventTray {
        override val title get() = standing.name
    }

    data class Player(val stats: V3EventPlayerStats) : EventTray {
        override val title get() = stats.player.name
    }
}

// MARK: Loading

private fun LazyListScope.savedNotice(what: String, state: ListLoadState, course: SwitchCourse) {
    if (state !is ListLoadState.ShowingSaved) return
    item(key = "saved") {
        SavedDataNotice(what, state.message, state.isOffline, Modifier.slidesIn(course).gutter().padding(top = SectionTop))
    }
}

/** Stands in for a section that is made from the event's details until those are there. */
private fun LazyListScope.noDetail(section: EventSection, state: ListLoadState, course: SwitchCourse, onRetry: () -> Unit) {
    item(key = "${section.name} none") {
        Column(Modifier.slidesIn(course).gutter().padding(top = SectionTop).holdsPage()) {
            if (state is ListLoadState.Failed) {
                FailureState("Event unavailable", state.message, state.retryable, onRetry = onRetry)
            } else {
                SkeletonRows(5)
            }
        }
    }
}
