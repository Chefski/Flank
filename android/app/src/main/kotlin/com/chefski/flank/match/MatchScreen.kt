package com.chefski.flank.match

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chefski.flank.AppGraph
import com.chefski.flank.LocalGraph
import com.chefski.flank.R
import com.chefski.flank.data.facts.MatchBoard
import com.chefski.flank.data.facts.MatchFacts
import com.chefski.flank.data.facts.PageReveal
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.store.MatchDetailLoadState
import com.chefski.flank.data.store.MatchDetailStore
import com.chefski.flank.data.store.PlayerPhotosStore
import com.chefski.flank.design.ChipPicker
import com.chefski.flank.design.CircleIconButton
import com.chefski.flank.design.DetailScreen
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.HiddenResults
import com.chefski.flank.design.Notice
import com.chefski.flank.design.PillButton
import com.chefski.flank.design.SkeletonCard
import com.chefski.flank.design.SkeletonGroup
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.appearIn
import com.chefski.flank.design.gutter
import com.chefski.flank.design.holdsPage
import com.chefski.flank.design.pinnedHeader
import com.chefski.flank.design.rememberSwitchCourse
import com.chefski.flank.design.slidesIn
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page
import com.chefski.flank.platform.openWebPage
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the match page keeps while it is open, also while it is behind another page. */
class MatchModel(matchId: Int, graph: AppGraph) : ViewModel() {
    val store = MatchDetailStore(matchId, graph.matchDetails)
    val photos = PlayerPhotosStore(graph.api)
    /** Earlier meetings are other matches, so showing this one's result doesn't show theirs. */
    val historyReveal = mutableStateOf(PageReveal())
}

/** One match: its card, what to do about it, and the details in as few tabs as they need. */
@Composable
fun MatchScreen(matchId: Int) {
    val graph = LocalGraph.current
    val model = viewModel { MatchModel(matchId, graph) }
    val state by model.store.state.collectAsStateWithLifecycle()
    val spoilers by graph.spoilers.state.collectAsStateWithLifecycle()
    val seed = LocalMatchSeeds.current[matchId]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val detail = state.detail
    val isStale = (state.loadState as? MatchDetailLoadState.Loaded)?.isStale == true
    val hidesResult = spoilers.hidesResult(matchId, detail?.status ?: seed?.status ?: V3MatchStatus.Completed)

    LoadsAndFollows(model.store) { fresh, askedAt -> graph.follows.update(fresh, askedAt) }

    val board = remember(detail) { detail?.let(::MatchBoard) }
    val sections = remember(board) { board?.sections.orEmpty() }
    var picked by rememberSaveable { mutableStateOf(MatchBoard.Section.Overview) }
    val section = if (picked in sections) picked else MatchBoard.Section.Overview
    val course = rememberSwitchCourse(section, MatchBoard.Section.entries)
    // The map picked in any of the tabs, so it stays picked in the others. Null is all.
    var mapId by rememberSaveable { mutableStateOf<Int?>(null) }
    var playersTeam by rememberSaveable { mutableIntStateOf(0) }

    val facts = remember(detail, seed) { detail?.let { MatchFacts(it) } ?: seed?.let { MatchFacts(it) } }

    DetailScreen(
        title = barTitle(board, facts, isScoreShown = !hidesResult),
        resetKey = section,
        onRefresh = { model.store.load(forceRefresh = true) },
        trailing = {
            val url = detail?.url ?: seed?.url
            if (url != null) CircleIconButton(R.drawable.ic_open, "View on VLR.GG") { context.openWebPage(url) }
        },
    ) {
        // One card through loading and refreshes, so its score rolls and nothing jumps when the
        // details land. Until then the list's own copy of the match fills it.
        item(key = "card") {
            if (facts != null) {
                MatchCard(
                    rememberShownFacts(facts),
                    Modifier.gutter().padding(top = 8.dp).fillMaxWidth().travelsAs(matchId),
                    isHero = true,
                    linksTeams = true,
                )
            } else if (state.loadState !is MatchDetailLoadState.Failed) {
                SkeletonCard(280.dp, Modifier.gutter().padding(top = 8.dp))
            }
        }
        val failure = state.loadState as? MatchDetailLoadState.Failed
        when {
            board != null -> {
                item(key = "actions") {
                    Column(
                        Modifier.gutter().padding(top = 12.dp).appearIn(0),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        MatchActions(board.detail, isStale)
                        if (isStale) Notice("Showing a saved copy. Pull to try again.", icon = R.drawable.ic_offline)
                    }
                }
                if (hidesResult) {
                    item(key = "hidden") { HiddenMatch(board.detail) { graph.spoilers.reveal(matchId) } }
                } else {
                    if (sections.size > 1) {
                        pinnedHeader {
                            ChipPicker(
                                "Match detail section", sections, section, { picked = it }, Modifier.padding(top = 6.dp, bottom = 2.dp),
                            ) { Text(it.title) }
                        }
                    }
                    item(key = section.name, contentType = "section") {
                        Box(Modifier.fillMaxWidth().padding(top = 12.dp).slidesIn(course).holdsPage().appearIn(2)) {
                            when (section) {
                                MatchBoard.Section.Overview -> MatchOverview(board, onPlayers = {
                                    mapId = it.id
                                    picked = MatchBoard.Section.Players
                                })
                                MatchBoard.Section.Players -> MatchPlayers(
                                    board, model.photos, mapId, playersTeam, onMap = { mapId = it }, onTeam = { playersTeam = it },
                                )
                                MatchBoard.Section.Rounds -> MatchRounds(board, mapId, onMap = { mapId = it })
                                MatchBoard.Section.Economy -> MatchEconomy(board, mapId, onMap = { mapId = it })
                                MatchBoard.Section.History -> {
                                    var reveal by model.historyReveal
                                    if (reveal.hidesResults(spoilers)) {
                                        HiddenResults(
                                            "Earlier results are hidden",
                                            "They may be from matches you haven’t watched yet.",
                                            "Show results",
                                        ) { reveal = reveal.shown(spoilers) }
                                    } else {
                                        MatchHistory(board)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            failure != null -> item(key = "failure") {
                Column(Modifier.gutter().padding(top = if (seed == null) 80.dp else 12.dp)) {
                    // The list's copy of the match still has the score.
                    if (seed != null && hidesResult) {
                        PillButton("Show result", isQuiet = true) { graph.spoilers.reveal(matchId) }
                    }
                    FailureState("Couldn’t load the match", failure.message, failure.retryable) {
                        scope.launch { model.store.load() }
                    }
                }
            }
            else -> item(key = "loading") {
                SkeletonGroup(Modifier.gutter().padding(top = 12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        SkeletonCard(54.dp, radius = 27.dp)
                        SkeletonRows(5)
                    }
                }
            }
        }
    }
}

/**
 * Loads the match, then keeps its score fresh while the page is on screen, counting from the
 * last fetch: coming back after 30 s or more refreshes straight away. A scheduled match starts
 * refreshing once its start time passes; failing refreshes back off.
 */
@Composable
private fun LoadsAndFollows(store: MatchDetailStore, onFresh: suspend (V3MatchDetail, Instant) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(store, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            store.load()
            while (true) {
                val wait = store.state.value.autoRefreshDelay(Instant.now())
                if (wait == null) {
                    // Finished, or without a start time to wait for. A pull may change that.
                    delay(30_000)
                } else if (wait.isPositive()) {
                    delay(wait)
                } else {
                    store.load(forceRefresh = true)
                }
            }
        }
    }
    val state by store.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.lastFreshAt) {
        val detail = state.detail
        val askedAt = state.lastFreshAt
        if (detail != null && askedAt != null) onFresh(detail, askedAt)
    }
}

/** The score once the card has scrolled away: "JL 2–1 MIR". */
private fun barTitle(board: MatchBoard?, facts: MatchFacts?, isScoreShown: Boolean): String? {
    if (board == null) {
        return facts?.let { "${it.first?.name ?: "TBD"} vs ${it.second?.name ?: "TBD"}" }
    }
    val one = board.shortName(0)
    val two = board.shortName(1)
    val first = board.team(0)?.score
    val second = board.team(1)?.score
    return if (isScoreShown && facts?.hasScore == true && first != null && second != null) "$one $first–$second $two" else "$one vs $two"
}

@Composable
private fun HiddenMatch(detail: V3MatchDetail, onShow: () -> Unit) {
    val isLive = detail.status == V3MatchStatus.Live
    HiddenResults(
        "No spoilers",
        if (isLive) "The score and everything about the maps so far are hidden." else "The score and everything about the maps are hidden.",
        if (isLive) "Show score" else "Show result",
        onShow = onShow,
    )
}

/** Opens a map's replay, at a round when one was picked. */
@Composable
internal fun rememberOpenReplay(board: MatchBoard): (gameId: Int, round: Int?) -> Unit {
    val open = LocalOpen.current
    return { gameId, round -> open(Page.Replay(board.detail.id, gameId, round)) }
}
