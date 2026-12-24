package com.chefski.flank.rankings

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chefski.flank.AppGraph
import com.chefski.flank.LocalGraph
import com.chefski.flank.data.model.PlayerStats
import com.chefski.flank.data.model.RankingsBoard
import com.chefski.flank.data.model.StatsPeriod
import com.chefski.flank.data.model.StatsRegion
import com.chefski.flank.data.store.RankingsState
import com.chefski.flank.data.store.RankingsStore
import com.chefski.flank.data.store.StatsState
import com.chefski.flank.data.store.StatsStore
import com.chefski.flank.design.Flank
import com.chefski.flank.design.HidesKeyboardOnDrag
import com.chefski.flank.design.ItemTray
import com.chefski.flank.design.ScreenScaffold
import com.chefski.flank.design.TextTabs
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pinnedHeader
import com.chefski.flank.design.rememberSwitchCourse
import com.chefski.flank.nav.LocalTabVisit
import kotlinx.coroutines.launch

/** The two boards of the Rankings tab, kept while other tabs and pages are showing. */
class RankingsModel(graph: AppGraph) : ViewModel() {
    val teams = RankingsStore(graph.api, graph.cache)
    val players = StatsStore(graph.api, graph.cache)

    internal suspend fun fetchTeams(choice: RankingsChoice) = teams.fetch(choice.region)

    internal suspend fun fetchPlayers(choice: RankingsChoice) = players.fetch(choice.playersRegion.rawValue, choice.period.rawValue)

    internal suspend fun fetchShown(choice: RankingsChoice) =
        if (choice.board == RankingsBoard.Teams) fetchTeams(choice) else fetchPlayers(choice)
}

/** What is picked on the Rankings tab. */
internal data class RankingsChoice(
    /** Where the teams are from. One of the API's ids. */
    val region: String,
    val board: RankingsBoard = RankingsBoard.Teams,
    val playersRegion: StatsRegion = StatsRegion.All,
    val period: StatsPeriod = StatsPeriod.Month,
) {
    companion object {
        val Saver = listSaver<RankingsChoice, String>(
            save = { listOf(it.region, it.board.name, it.playersRegion.name, it.period.name) },
            restore = { (region, board, playersRegion, period) ->
                RankingsChoice(
                    region, RankingsBoard.valueOf(board), StatsRegion.valueOf(playersRegion), StatsPeriod.valueOf(period),
                )
            },
        )
    }
}

/** The Rankings tab: the teams of a region and the numbers of players, on one screen. */
@Composable
fun RankingsScreen() {
    val graph = LocalGraph.current
    val model = viewModel { RankingsModel(graph) }
    val teams by model.teams.state.collectAsStateWithLifecycle()
    val players by model.players.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // The default region counts once, so changing it in Settings doesn't swap a list someone is
    // already looking at.
    var choice by rememberSaveable(stateSaver = RankingsChoice.Saver) {
        mutableStateOf(RankingsChoice(graph.preferences.defaultRegion.value))
    }
    // Player stats wait until their board is first picked: every load has VLR.GG read again.
    var hasShownPlayers by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(choice.board) { if (choice.board == RankingsBoard.Players) hasShownPlayers = true }

    LaunchedEffect(choice.region) { model.fetchTeams(choice) }
    LaunchedEffect(hasShownPlayers, choice.playersRegion, choice.period) {
        if (hasShownPlayers) model.fetchPlayers(choice)
    }

    Rankings(
        choice, teams, players,
        onChoice = { choice = it },
        onRefresh = { model.fetchShown(choice) },
        onRetry = { scope.launch { model.fetchShown(choice) } },
    )
}

@Composable
internal fun Rankings(
    choice: RankingsChoice,
    teams: RankingsState,
    players: StatsState,
    onChoice: (RankingsChoice) -> Unit,
    onRefresh: suspend () -> Unit,
    onRetry: () -> Unit,
) {
    val list = rememberVisitListState()
    val course = rememberSwitchCourse(choice.board, RankingsBoard.entries)
    var search by rememberSaveable(stateSaver = TeamSearchSaver) { mutableStateOf(null) }
    // The podium that has already sprung up. Coming back to it finds it standing.
    var seenPodium by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var openedStats by remember { mutableStateOf<PlayerStats?>(null) }
    // Three columns of names don't survive the largest text sizes; plain rows do.
    val hasPodium = !Flank.isLargeText
    HidesKeyboardOnDrag(list)

    ScreenScaffold("Rankings", state = list, resetKey = choice.board, onRefresh = onRefresh) {
        pinnedHeader {
            TextTabs(choice.board, RankingsBoard.entries.map { it to it.title }, Modifier.gutter()) { onChoice(choice.copy(board = it)) }
        }
        when (choice.board) {
            RankingsBoard.Teams -> {
                item(key = "team filters") {
                    TeamFilters(
                        choice.region, { onChoice(choice.copy(region = it)) }, search, { search = it }, course,
                    )
                }
                teamsBoard(teams, search?.trim().orEmpty(), hasPodium, seenPodium, { seenPodium = it }, course, onRetry)
            }
            RankingsBoard.Players -> {
                item(key = "player filters") { PlayerFilters(choice, onChoice, course) }
                playersBoard(players, "${choice.playersRegion} ${choice.period}", course, onOpen = { openedStats = it }, onRetry)
            }
        }
    }
    ItemTray(openedStats, PlayerStats::player, { openedStats = null }) { PlayerStatsDetails(it) }
}

/** The list's place, kept while a page is open on top of it but not from one visit to the tab to the next. */
@Composable
private fun rememberVisitListState(): LazyListState {
    val visit = LocalTabVisit.current
    val saver = remember(visit) {
        Saver<LazyListState, List<Int>>(
            save = { listOf(visit, it.firstVisibleItemIndex, it.firstVisibleItemScrollOffset) },
            restore = { (savedOn, index, offset) -> if (savedOn == visit) LazyListState(index, offset) else null },
        )
    }
    return rememberSaveable(saver = saver) { LazyListState() }
}
