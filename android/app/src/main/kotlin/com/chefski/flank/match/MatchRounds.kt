package com.chefski.flank.match

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chefski.flank.R
import com.chefski.flank.data.facts.MatchBoard
import com.chefski.flank.data.facts.RoundHalf
import com.chefski.flank.data.facts.RoundWinMethod
import com.chefski.flank.data.facts.accessibilityLabel
import com.chefski.flank.data.facts.outcome
import com.chefski.flank.data.model.V3Game
import com.chefski.flank.data.model.V3Round
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankIcon
import com.chefski.flank.design.Motion
import com.chefski.flank.design.PillButton
import com.chefski.flank.design.ScorePair
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.gutter
import com.chefski.flank.design.medium
import com.chefski.flank.design.pressableChoice
import com.chefski.flank.design.rememberSwitchCourse
import com.chefski.flank.design.semibold
import com.chefski.flank.design.slidesIn

/** One map, round by round. */
@Composable
internal fun MatchRounds(board: MatchBoard, mapId: Int?, onMap: (Int?) -> Unit) {
    val games = remember(board) { board.gamesWithRounds }
    val game = games.firstOrNull { it.id == mapId } ?: games.firstOrNull { it.id == board.liveGameId } ?: games.firstOrNull() ?: return
    Column(Modifier.fillMaxWidth().gutter(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (games.size > 1) MapPicker(board, games, game.id, includesAll = false, onSelect = onMap)
        Box(Modifier.slidesIn(rememberSwitchCourse(game.id, games.map { it.id }))) { RoundBoard(board, game) }
    }
}

/**
 * The map's halves as two lanes, one per team: a round sits in the lane of whoever won it, so
 * who was on top, and when, reads without knowing the colours. The picked round is spelled out
 * above.
 */
@Composable
private fun RoundBoard(board: MatchBoard, game: V3Game) {
    val rounds = remember(game) { game.rounds.sortedBy { it.number } }
    // Null follows the latest round, which matters while the map is live.
    var picked by rememberSaveable(game.id) { mutableStateOf<Int?>(null) }
    val round = rounds.firstOrNull { it.number == picked } ?: rounds.lastOrNull() ?: return
    val openReplay = rememberOpenReplay(board)

    Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
        Headline(board, round)
        Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
            for (half in remember(game) { RoundHalf.of(game) }) Lanes(board, half.title, half.rounds, round.number) { picked = it }
        }
        if (board.canReplay(game)) PillButton("Replay round ${round.number}", isQuiet = true) { openReplay(game.id, round.number) }
    }
}

@Composable
private fun Headline(board: MatchBoard, round: V3Round) {
    val spoken = board.accessibilityLabel(round)
    Column(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            HeadlineTeam(board, 0, Modifier.weight(1f))
            ScorePair(
                round.scoreAfter.team1, round.scoreAfter.team2,
                Type.display(48f.coerceAtMost(72f / LocalDensity.current.fontScale)).bold, spacing = 4.dp,
            )
            HeadlineTeam(board, 1, Modifier.weight(1f))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(board.outcome(round), style = Type.body.semibold, textAlign = TextAlign.Center)
            Text(
                listOfNotNull("Round ${round.number}", RoundWinMethod.of(round)?.title).joinToString(" · "),
                style = Type.subheadline,
                color = Flank.colors.inkSoft,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun HeadlineTeam(board: MatchBoard, position: Int, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        TintDot(position)
        Text(
            board.shortName(position), style = Type.subheadline.semibold, textAlign = TextAlign.Center, maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// MARK: Lanes

@Composable
private fun Lanes(board: MatchBoard, title: String, rounds: List<V3Round>, selected: Int, onPick: (Int) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.semantics { heading() }, style = Type.subheadline.medium, color = Flank.colors.inkSoft)
        // Lines the first and last dots up with the page's margins.
        Row(Modifier.fillMaxWidth().offset(x = (-3).dp)) {
            for (index in 0 until RoundHalf.ROUNDS_PER_ROW) {
                val round = rounds.getOrNull(index)
                if (round == null) {
                    Spacer(Modifier.weight(1f))
                    continue
                }
                val isSelected = round.number == selected
                val spoken = board.accessibilityLabel(round)
                val fill by animateColorAsState(
                    if (isSelected) Flank.colors.surfaceStrong else Flank.colors.surfaceStrong.copy(alpha = 0f), Motion.select(), label = "round",
                )
                Column(
                    Modifier
                        .weight(1f)
                        .pressableChoice(isSelected) {
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            onPick(round.number)
                        }
                        .semantics { contentDescription = spoken }
                        .background(fill, CircleShape)
                        .padding(vertical = 5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    for (position in 0..1) RoundDot(round, position)
                }
            }
        }
    }
}

@Composable
private fun RoundDot(round: V3Round, position: Int) {
    val isWon = round.winner.position == position
    Box(
        Modifier
            .padding(horizontal = 3.dp)
            .widthIn(max = 30.dp)
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(if (isWon) MatchTint.of(position) else Color.Transparent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (isWon) {
            RoundWinMethod.of(round)?.let { FlankIcon(it.icon, size = 14.dp, color = Flank.colors.onInk) }
        } else {
            Spacer(Modifier.size(5.dp).background(Flank.colors.inkFaint, CircleShape))
        }
    }
}

@get:DrawableRes
internal val RoundWinMethod.icon: Int
    get() = when (kind) {
        RoundWinMethod.Kind.Elimination -> R.drawable.ic_close
        RoundWinMethod.Kind.Defuse -> R.drawable.ic_defuse
        RoundWinMethod.Kind.Detonation -> R.drawable.ic_fire
        RoundWinMethod.Kind.Time -> R.drawable.ic_clock
        RoundWinMethod.Kind.Other -> R.drawable.ic_dot
    }

