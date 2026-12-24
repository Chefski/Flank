package com.chefski.flank.replay

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.chefski.flank.R
import com.chefski.flank.data.facts.ReplayAliveCount
import com.chefski.flank.data.facts.ReplayEventText
import com.chefski.flank.data.facts.ReplayTeamInfo
import com.chefski.flank.data.facts.RoundWinMethod
import com.chefski.flank.data.model.ReplayEvent
import com.chefski.flank.data.model.ReplayEventKind
import com.chefski.flank.data.model.ReplayRound
import com.chefski.flank.data.model.ReplayTeamSlot
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankIcon
import com.chefski.flank.design.LocalReduceMotion
import com.chefski.flank.design.Motion
import com.chefski.flank.design.Press
import com.chefski.flank.design.Radius
import com.chefski.flank.design.ScorePair
import com.chefski.flank.design.pageGutter
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.fixed
import com.chefski.flank.design.medium
import com.chefski.flank.design.pressable
import com.chefski.flank.design.pressableChoice
import com.chefski.flank.design.semibold
import com.chefski.flank.design.tabular
import com.chefski.flank.match.AgentIcon
import com.chefski.flank.match.MatchTint
import com.chefski.flank.match.TintDot
import kotlin.math.roundToInt

// MARK: Score

/** The score after the round, which side each team was on, and how the round ended. */
@Composable
internal fun ReplayScoreHeader(round: ReplayRound, teams: ReplayTeamInfo, modifier: Modifier = Modifier) {
    val spoken = teams.accessibilityLabel(round)
    Column(
        modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = spoken
            heading()
        },
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            HeaderTeam(ReplayTeamSlot.Team1, round, teams, Modifier.weight(1f))
            val size = 44f.coerceAtMost(68f / LocalDensity.current.fontScale)
            ScorePair(round.score.team1, round.score.team2, Type.display(size).bold, spacing = 4.dp)
            HeaderTeam(ReplayTeamSlot.Team2, round, teams, Modifier.weight(1f))
        }
        Text(
            teams.outcome(round),
            style = Type.subheadline,
            color = Flank.colors.inkSoft,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun HeaderTeam(slot: ReplayTeamSlot, round: ReplayRound, teams: ReplayTeamInfo, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TintDot(slot.position)
            Text(teams.tag(slot), style = Type.headline, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        teams.side(slot, round)?.let { Text(it, style = Type.footnote.medium, color = Flank.colors.inkSoft, maxLines = 1) }
    }
}

// MARK: Rounds

/** Every round as a number in its winner's colour. The picked one is filled. */
@Composable
internal fun ReplayRoundStrip(rounds: List<ReplayRound>, selection: Int, teams: ReplayTeamInfo, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val index = rounds.indexOfFirst { it.number == selection }.coerceAtLeast(0)
    val state = rememberLazyListState(index)
    val reduceMotion = LocalReduceMotion.current
    var hasCentred by remember { mutableStateOf(false) }
    // Opening, closing or turning the phone changes where the middle is.
    val width by remember(state) { derivedStateOf { state.layoutInfo.viewportSize.width } }
    LaunchedEffect(index, width) {
        val size = state.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: return@LaunchedEffect
        val offset = -(width - size) / 2 + state.layoutInfo.beforeContentPadding
        if (hasCentred && !reduceMotion) state.animateScrollToItem(index, offset) else state.scrollToItem(index, offset)
        hasCentred = true
    }
    LazyRow(
        modifier.fillMaxWidth().semantics { contentDescription = "Rounds" },
        state,
        contentPadding = PaddingValues(horizontal = pageGutter),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(rounds, { _, round -> round.number }) { at, round ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (at > 0 && rounds[at - 1].phase != round.phase) {
                    // Half-time.
                    Spacer(Modifier.padding(start = 4.dp, end = 10.dp).size(4.dp).background(Flank.colors.inkFaint, CircleShape))
                }
                RoundChip(round, round.number == selection, teams) { onSelect(round.number) }
            }
        }
    }
}

@Composable
private fun RoundChip(round: ReplayRound, isSelected: Boolean, teams: ReplayTeamInfo, onClick: () -> Unit) {
    val tint = MatchTint.of(round.winner.position)
    val fill by animateColorAsState(if (isSelected) tint else tint.copy(alpha = 0.12f), Motion.select(), label = "round")
    val text by animateColorAsState(if (isSelected) Flank.colors.onInk else tint, Motion.select(), label = "number")
    val winner = if (round.winner == ReplayTeamSlot.Unknown) "winner unknown" else "won by ${teams.name(round.winner)}"
    val spoken = listOfNotNull("Round ${round.number}", winner, RoundWinMethod.of(round.endReason)?.title).joinToString(", ")
    Box(
        Modifier
            .pressableChoice(isSelected, onClick = onClick)
            .semantics { contentDescription = spoken }
            .padding(vertical = 5.dp)
            .size(38.dp)
            .background(fill, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Text("${round.number}", Modifier.clearAndSetSemantics {}, style = Type.subheadline.bold.tabular.fixed(15.dp), color = text) }
}

// MARK: Scrubber

/**
 * The round as a track of its events, coloured by who did it. Tap or drag anywhere on it; the
 * knob springs to the nearest event.
 */
@Composable
internal fun ReplayScrubber(round: ReplayRound, selection: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val events = round.events
    val last = events.lastIndex
    val haptics = LocalHapticFeedback.current
    var isDragging by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(selection)
    val select by rememberUpdatedState { index: Int ->
        if (index != current && index in events.indices) {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            onSelect(index)
        }
    }
    val knob by animateFloatAsState(selection.toFloat(), Motion.select(), label = "knob")
    val grown by animateFloatAsState(if (isDragging && !LocalReduceMotion.current) 1.12f else 1f, Motion.press(), label = "grown")
    val tints = listOf(MatchTint.first, MatchTint.second)
    val unknown = Flank.colors.inkSoft
    val knobColor by animateColorAsState(
        events.getOrNull(selection)?.slot?.position?.let(tints::get) ?: Flank.colors.ink, Motion.select(), label = "color",
    )
    val track = Flank.colors.surface
    val onKnob = Flank.colors.onInk
    val spike = painterResource(R.drawable.ic_spike)
    val defuse = painterResource(R.drawable.ic_defuse)
    val summary = events.getOrNull(selection)?.let(ReplayEventText::summary).orEmpty()

    Spacer(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .semantics {
                contentDescription = "Round timeline"
                stateDescription = "Event ${selection + 1} of ${events.size}, $summary"
                if (last > 0) {
                    progressBarRangeInfo = ProgressBarRangeInfo(selection.toFloat(), 0f..last.toFloat(), last - 1)
                    setProgress { select(it.roundToInt()); true }
                }
            }
            .pointerInput(round.number, last) {
                fun indexAt(x: Float): Int {
                    if (last <= 0) return 0
                    val end = size.height / 2f
                    return ((x - end) / ((size.width - end * 2) / last)).roundToInt().coerceIn(0, last)
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // Up or down is the page scrolling, not the timeline.
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    if (drag == null) {
                        if (currentEvent.changes.all { !it.pressed && !it.isConsumed }) select(indexAt(down.position.x))
                        return@awaitEachGesture
                    }
                    isDragging = true
                    select(indexAt(drag.position.x))
                    horizontalDrag(drag.id) {
                        it.consume()
                        select(indexAt(it.position.x))
                    }
                    isDragging = false
                }
            }
            .drawBehind {
                val bar = 44.dp.toPx()
                val middle = size.height / 2
                drawRoundRect(track, Offset(0f, middle - bar / 2), size.copy(height = bar), CornerRadius(bar / 2))
                fun x(index: Float) = if (last <= 0) size.width / 2 else middle + index * (size.width - middle * 2) / last
                drawCircle(knobColor, 18.dp.toPx() * grown, Offset(x(knob), middle))
                events.forEachIndexed { index, event ->
                    val color = if (index == selection) onKnob else event.slot.position?.let(tints::get) ?: unknown
                    val at = Offset(x(index.toFloat()), middle)
                    val icon = when (event.kind) {
                        ReplayEventKind.Plant -> spike
                        ReplayEventKind.Defuse -> defuse
                        ReplayEventKind.Kill, ReplayEventKind.Unknown -> null
                    }
                    if (icon == null) {
                        drawCircle(color, 5.dp.toPx(), at)
                    } else {
                        val side = 18.dp.toPx()
                        translate(at.x - side / 2, at.y - side / 2) {
                            with(icon) { draw(Size(side, side), colorFilter = ColorFilter.tint(color)) }
                        }
                    }
                }
            },
    )
}

// MARK: What happened

/** One of the round's kills and spike plays. The moment on the map is lit up. */
@Composable
internal fun ReplayFeedRow(
    event: ReplayEvent,
    teams: ReplayTeamInfo,
    agents: Map<String, String>,
    alive: ReplayAliveCount,
    isCurrent: Boolean,
    onClick: (() -> Unit)?,
) {
    val lit by animateFloatAsState(if (isCurrent) 1f else 0f, Motion.reduced(), label = "lit")
    val surface = Flank.colors.surface
    val spoken = ReplayEventText.spoken(event, teams).let {
        if (event.kind == ReplayEventKind.Kill) "$it. ${alive.team1} versus ${alive.team2} left" else it
    }
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                val outset = 12.dp.toPx()
                drawRoundRect(
                    surface, Offset(-outset, 0f), size.copy(width = size.width + outset * 2),
                    CornerRadius(Radius.medium.toPx()), alpha = lit,
                )
            }
            .then(if (onClick == null) Modifier else Modifier.pressable(Press.Card, label = "Show this moment on the map", onClick = onClick))
            .clearAndSetSemantics { contentDescription = spoken }
            .padding(vertical = 8.dp)
            .defaultMinSize(minHeight = 36.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val timeWidth = with(LocalDensity.current) { 34.dp * fontScale.coerceAtLeast(1f) }
        Text(event.time ?: "–", Modifier.widthIn(min = timeWidth), style = Type.footnote.tabular, color = Flank.colors.inkSoft)
        FeedIcon(event, agents)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(headline(event), style = Type.subheadline.bold, color = Flank.colors.inkSoft)
            ReplayEventText.detail(event, agents)?.let { Text(it, style = Type.footnote, color = Flank.colors.inkSoft) }
        }
        if (event.kind == ReplayEventKind.Kill) Text("${alive.team1}v${alive.team2}", style = Type.subheadline.semibold.tabular)
    }
}

@Composable
private fun FeedIcon(event: ReplayEvent, agents: Map<String, String>) {
    val icon = when (event.kind) {
        ReplayEventKind.Kill -> if (event.isSpikeKill) R.drawable.ic_fire else null
        ReplayEventKind.Plant -> R.drawable.ic_spike
        ReplayEventKind.Defuse -> R.drawable.ic_defuse
        ReplayEventKind.Unknown -> R.drawable.ic_dot
    }
    if (icon == null) {
        AgentIcon(event.player?.let(agents::get), size = 32.dp)
    } else {
        Box(Modifier.size(32.dp).background(MatchTint.of(event.slot.position), CircleShape), contentAlignment = Alignment.Center) {
            FlankIcon(icon, size = 18.dp, color = Flank.colors.onInk)
        }
    }
}

@Composable
private fun headline(event: ReplayEvent) = buildAnnotatedString {
    val actor = SpanStyle(MatchTint.of(event.slot.position))
    val victim = SpanStyle(MatchTint.of(event.victimSlot.position))
    val site = event.site?.takeIf(String::isNotBlank)?.let { " on $it" }.orEmpty()
    when (event.kind) {
        ReplayEventKind.Kill -> {
            if (event.isSpikeKill) append("Spike") else withStyle(actor) { append(ReplayEventText.actor(event)) }
            append(" killed ")
            withStyle(victim) { append(ReplayEventText.victim(event)) }
        }
        ReplayEventKind.Plant -> {
            withStyle(actor) { append(ReplayEventText.actor(event)) }
            append(" planted$site")
        }
        ReplayEventKind.Defuse -> {
            withStyle(actor) { append(ReplayEventText.actor(event)) }
            append(" defused$site")
        }
        ReplayEventKind.Unknown -> append("Round event")
    }
}

