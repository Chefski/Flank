package com.chefski.flank.replay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chefski.flank.AppGraph
import com.chefski.flank.LocalGraph
import com.chefski.flank.data.facts.FlankNumbers
import com.chefski.flank.data.facts.MatchBoard
import com.chefski.flank.data.facts.ReplayAliveCount
import com.chefski.flank.data.facts.ReplayEventText
import com.chefski.flank.data.facts.ReplayFrame
import com.chefski.flank.data.facts.ReplayTeamInfo
import com.chefski.flank.data.facts.hasPlotData
import com.chefski.flank.data.model.ReplayRound
import com.chefski.flank.data.model.ReplayTeamSlot
import com.chefski.flank.data.store.MatchDetailStore
import com.chefski.flank.data.store.MatchReplayState
import com.chefski.flank.data.store.MatchReplayStore
import com.chefski.flank.design.DetailBar
import com.chefski.flank.design.DetailScreen
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.HiddenResults
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalReduceMotion
import com.chefski.flank.design.LocalWindowLayout
import com.chefski.flank.design.Radius
import com.chefski.flank.design.RefreshBox
import com.chefski.flank.design.SavedDataNotice
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SkeletonCard
import com.chefski.flank.design.SkeletonGroup
import com.chefski.flank.design.SmallPillButton
import com.chefski.flank.design.TextTabs
import com.chefski.flank.design.Tray
import com.chefski.flank.design.Type
import com.chefski.flank.design.gutter
import com.chefski.flank.design.medium
import com.chefski.flank.design.tabular
import com.chefski.flank.match.AgentIcon
import com.chefski.flank.match.MatchTint
import kotlinx.coroutines.launch

/** What the replay page keeps while it is open. */
class ReplayModel(matchId: Int, gameId: Int, private val graph: AppGraph) : ViewModel() {
    /** The match, for names and logos. Answered from memory when it was opened from there. */
    val match = MatchDetailStore(matchId, graph.matchDetails)
    val replay = mutableStateOf<MatchReplayStore?>(null)

    private val matchId = matchId
    private val gameId = gameId

    /** The first load may reuse a saved copy; "Try again" and "Check again" don't. */
    suspend fun load(force: Boolean = false) {
        val store = replay.value ?: run {
            match.load()
            val board = match.state.value.detail?.let(::MatchBoard)
            // Otherwise a partial replay would be saved as final.
            val isInProgress = board?.detail?.games?.firstOrNull { it.id == gameId }?.let(board::isInProgress) == true
            MatchReplayStore(matchId, gameId, isInProgress, graph.api, graph.cache).also { replay.value = it }
        }
        store.load(force)
    }
}

/**
 * Round-by-round replay of one map: the score, a plot of positions with a timeline to scrub, and
 * what happened in order. Buys and the legend are a tap away.
 */
@Composable
fun ReplayScreen(matchId: Int, gameId: Int, initialRound: Int?) {
    val graph = LocalGraph.current
    val model = viewModel { ReplayModel(matchId, gameId, graph) }
    LaunchedEffect(model) { model.load() }
    val spoilers by graph.spoilers.state.collectAsStateWithLifecycle()
    // Spoiler-free mode can be turned on while a replay is open in another tab.
    if (spoilers.hidesResult(matchId)) return HiddenReplay { graph.spoilers.reveal(matchId) }
    val match by model.match.state.collectAsStateWithLifecycle()
    val state = model.replay.value?.state?.collectAsStateWithLifecycle()?.value ?: MatchReplayState.Loading
    ReplayPage(
        state,
        board = remember(match.detail) { match.detail?.let(::MatchBoard) },
        gameId,
        initialRound,
        onLoad = { model.load(force = true) },
    )
}

@Composable
private fun HiddenReplay(onShow: () -> Unit) {
    DetailScreen("Round replay") {
        item {
            HiddenResults(
                "No spoilers", "A replay shows the score and who won each round.", "Show replay",
                Modifier.padding(top = 60.dp), onShow,
            )
        }
    }
}

@Composable
fun ReplayPage(state: MatchReplayState, board: MatchBoard?, gameId: Int, initialRound: Int?, onLoad: suspend () -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val list = rememberLazyListState()
    val reduceMotion = LocalReduceMotion.current
    var selectedRound by rememberSaveable { mutableStateOf(initialRound) }
    var eventIndex by rememberSaveable { mutableIntStateOf(0) }
    var isShowingBuys by remember { mutableStateOf(false) }
    var isShowingLegend by remember { mutableStateOf(false) }

    val replay = (state as? MatchReplayState.Loaded)?.replay
    val mapName = board?.detail?.games?.firstOrNull { it.id == gameId }?.let(board::mapName)
        ?: replay?.map?.takeIf(String::isNotBlank)?.replaceFirstChar(Char::uppercase)
    val title = if (mapName != null) "$mapName replay" else "Round replay"

    val teams = remember(replay, board) { replay?.let { ReplayTeamInfo(it, board?.detail?.teams.orEmpty()) } }
    val frame = remember(replay) { replay?.let(ReplayFrame::of) }
    val round = replay?.rounds?.let { rounds -> rounds.firstOrNull { it.number == selectedRound } ?: rounds.firstOrNull() }
    val plotFrame = if (round?.events?.any { it.hasPlotData } == true) frame else null
    val current = eventIndex.coerceIn(0, (round?.events?.lastIndex ?: 0).coerceAtLeast(0))

    fun pickRound(number: Int) {
        if (number == round?.number) return
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        selectedRound = number
        eventIndex = 0
    }

    val extras = @Composable {
        Row(Modifier.gutter(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (round?.economy?.isNotEmpty() == true) SmallPillButton("Buys") { isShowingBuys = true }
            if (plotFrame != null) SmallPillButton("Legend") { isShowingLegend = true }
        }
    }

    // Standing like a laptop: the map on the upper half, everything to touch on the lower.
    val fold = LocalWindowLayout.current.tabletopFold
    if (fold != null && state is MatchReplayState.Loaded && replay != null && teams != null && round != null && plotFrame != null) {
        Column(Modifier.fillMaxSize().background(Flank.colors.canvas)) {
            Column(Modifier.height(fold.top).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                DetailBar(title, isTitleShown = true)
                Box(Modifier.fillMaxWidth().weight(1f).padding(bottom = 12.dp), contentAlignment = Alignment.Center) {
                    ReplayPlot(round, current, plotFrame, Modifier.spokenMoment(round, current, teams))
                }
            }
            Spacer(Modifier.height(fold.bottom - fold.top))
            val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            RefreshBox(onLoad, Modifier.fillMaxSize()) {
                LazyColumn(
                    Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp + bottom),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    state.refreshFailure?.let {
                        item { SavedDataNotice("replay", it.message, it.isOffline, Modifier.gutter()) }
                    }
                    item { ReplayScrubberWithMoment(round, current) { eventIndex = it } }
                    item { ReplayRoundStrip(replay.rounds, round.number, teams, onSelect = ::pickRound) }
                    item { ReplayScoreHeader(round, teams, Modifier.gutter()) }
                    item { extras() }
                    feed(round, teams, current) { eventIndex = it }
                }
            }
        }
    } else {
        // The score and rounds above the map, and the moment and timeline below it, have to fit
        // on the page with it.
        val plotSide = (LocalWindowLayout.current.height - 400.dp).coerceAtLeast(300.dp)
        DetailScreen(title, state = list, headingItems = if (replay == null) 0 else 1, onRefresh = onLoad) {
            when (state) {
                MatchReplayState.Loading -> item { ReplaySkeleton() }
                MatchReplayState.Empty -> item {
                    EmptyState(
                        Illustration.Chart, "No replay yet", Modifier.gutter().padding(top = 60.dp),
                        message = "VLR.GG hasn’t published a round-by-round replay for this map.",
                        actionTitle = "Check again", onAction = { scope.launch { onLoad() } },
                    )
                }
                is MatchReplayState.Failed -> item {
                    FailureState("Couldn’t load the replay", state.message, state.retryable, Modifier.gutter().padding(top = 60.dp)) {
                        scope.launch { onLoad() }
                    }
                }
                is MatchReplayState.Loaded -> if (teams != null && round != null) {
                    item(key = "score") {
                        Column(Modifier.padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            state.refreshFailure?.let { SavedDataNotice("replay", it.message, it.isOffline, Modifier.gutter()) }
                            ReplayScoreHeader(round, teams, Modifier.gutter().padding(top = 4.dp))
                        }
                    }
                    item(key = "rounds") { ReplayRoundStrip(state.replay.rounds, round.number, teams, onSelect = ::pickRound) }
                    if (plotFrame != null) {
                        item(key = "stage") {
                            Column(
                                Modifier.fillMaxWidth().padding(top = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                ReplayPlot(
                                    round, current, plotFrame,
                                    Modifier.gutter().widthIn(max = plotSide).fillMaxWidth().spokenMoment(round, current, teams),
                                )
                                ReplayScrubberWithMoment(round, current) { eventIndex = it }
                            }
                        }
                    }
                    item(key = "extras") { Box(Modifier.padding(top = 10.dp)) { extras() } }
                    feed(round, teams, if (plotFrame == null) null else current) { index ->
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        eventIndex = index
                        // The map this moment shows on may have scrolled away.
                        scope.launch { if (reduceMotion) list.scrollToItem(2) else list.animateScrollToItem(2) }
                    }
                }
            }
        }
    }

    if (round != null && teams != null) {
        Tray(isShowingBuys, "Round ${round.number} buys", { isShowingBuys = false }) { ReplayBuys(round, teams) }
        Tray(isShowingLegend, "On the map", { isShowingLegend = false }) { ReplayLegend(teams) }
    }
}

private fun Modifier.spokenMoment(round: ReplayRound, index: Int, teams: ReplayTeamInfo) = clearAndSetSemantics {
    val event = round.events.getOrNull(index) ?: return@clearAndSetSemantics
    contentDescription = "Map positions at ${event.time ?: "unknown time"}. ${ReplayEventText.positions(event, teams)}"
}

/** The moment spelled out, and the timeline to pick another. */
@Composable
private fun ReplayScrubberWithMoment(round: ReplayRound, current: Int, onSelect: (Int) -> Unit) {
    val event = round.events.getOrNull(current) ?: return
    Column(Modifier.gutter().fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(
                ReplayEventText.summary(event), Modifier.weight(1f), style = Type.headline,
                maxLines = if (Flank.isLargeText) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
            )
            Text(event.time ?: "–", style = Type.subheadline.medium.tabular, color = Flank.colors.inkSoft)
        }
        ReplayScrubber(round, current, onSelect = onSelect)
    }
}

/** @param current Null when there is no map to show moments on. */
private fun LazyListScope.feed(round: ReplayRound, teams: ReplayTeamInfo, current: Int?, onSelect: (Int) -> Unit) {
    val agents = round.agentsByPlayer
    val alive = ReplayAliveCount.after(round)
    item(key = "feed") {
        Column(Modifier.gutter().padding(top = 20.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle("What happened")
            if (round.events.isEmpty()) {
                Text("No kills or spike events were recorded for this round.", style = Type.callout, color = Flank.colors.inkSoft)
            }
        }
    }
    items(round.events.size, key = { "${round.number}-$it" }, contentType = { "event" }) { index ->
        Box(Modifier.gutter()) {
            ReplayFeedRow(
                round.events[index], teams, agents, alive[index], isCurrent = index == current,
                onClick = if (current == null) null else ({ onSelect(index) }),
            )
        }
    }
}

@Composable
private fun ReplaySkeleton() {
    SkeletonGroup(Modifier.gutter()) {
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            SkeletonCard(72.dp, radius = Radius.medium)
            SkeletonCard(44.dp, radius = 22.dp)
            Box(Modifier.fillMaxWidth().aspectRatio(1f).background(Flank.colors.surfaceStrong, RoundedCornerShape(Radius.large)))
        }
    }
}

// MARK: Trays

/** What each player bought, one team at a time. */
@Composable
private fun ReplayBuys(round: ReplayRound, teams: ReplayTeamInfo) {
    val slots = listOf(ReplayTeamSlot.Team1, ReplayTeamSlot.Team2).filter { round.buys(it).isNotEmpty() }
    var picked by remember { mutableStateOf(ReplayTeamSlot.Team1) }
    val slot = if (picked in slots) picked else slots.firstOrNull() ?: return
    val buys = round.buys(slot)
    val locale = LocalDateReading.current.locale
    fun number(value: Int) = FlankNumbers.whole(value, locale)
    TextTabs(slot, slots.map { it to teams.name(it) }) { picked = it }
    Text(
        "Spent ${number(buys.sumOf { it.spent ?: 0 })}, ${number(buys.sumOf { it.credits ?: 0 })} left",
        Modifier.padding(bottom = 6.dp), style = Type.subheadline.tabular, color = Flank.colors.inkSoft,
    )
    for (buy in buys) {
        ListRow(
            buy.player.ifBlank { "Unknown player" },
            subtitle = listOfNotNull(buy.weapon?.takeIf(String::isNotBlank), buy.armor.displayName).joinToString(" · "),
            leading = { AgentIcon(buy.agent) },
            trailing = {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(buy.spent?.let(::number) ?: "–")
                    buy.credits?.let { Text("${number(it)} left", style = Type.footnote.tabular, color = Flank.colors.inkSoft) }
                }
            },
        )
    }
}

/** What the marks on the plot mean. */
@Composable
private fun ReplayLegend(teams: ReplayTeamInfo) {
    val soft = Flank.colors.inkSoft
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        LegendLine(teams.name(ReplayTeamSlot.Team1)) { PlayerMark(null, null, MatchTint.first) }
        LegendLine(teams.name(ReplayTeamSlot.Team2)) { PlayerMark(null, null, MatchTint.second) }
        LegendLine("Where a player died, in their team’s colour") { DeathMark(soft, null) }
        LegendLine("The spike") { SpikeMark() }
        LegendLine("The shot, from killer to victim") {
            Spacer(Modifier.size(30.dp).drawBehind {
                drawLine(
                    soft, Offset(2.dp.toPx(), center.y), Offset(28.dp.toPx(), center.y), 2.dp.toPx(), StrokeCap.Round,
                    PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 6.dp.toPx())),
                )
            })
        }
    }
}

@Composable
private fun LegendLine(text: String, mark: @Composable () -> Unit) {
    Row(Modifier.defaultMinSize(minHeight = 32.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) { mark() }
        Text(text, style = Type.body)
    }
}
