package com.chefski.flank.events

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.chefski.flank.data.facts.EventBracketBlock
import com.chefski.flank.data.facts.MatchFacts
import com.chefski.flank.data.facts.note
import com.chefski.flank.data.model.V3EventMatch
import com.chefski.flank.design.ChipPicker
import com.chefski.flank.design.Flank
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalNow
import com.chefski.flank.design.LocalPane
import com.chefski.flank.design.Press
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SwitchCourse
import com.chefski.flank.design.Type
import com.chefski.flank.design.appearIn
import com.chefski.flank.design.gutter
import com.chefski.flank.design.medium
import com.chefski.flank.design.pressable
import com.chefski.flank.design.semibold
import com.chefski.flank.design.slidesIn
import com.chefski.flank.match.MatchRowLabel
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page

/** Brackets that share a round picker, on the round that was picked. */
internal class ShownBracket(
    val block: EventBracketBlock,
    val round: Int,
    /** The two rounds to show next to each other instead, on a page that is wide enough. */
    val pair: Pair<Int, Int>?,
    val course: SwitchCourse,
    val onRound: (Int) -> Unit,
) {
    /** The most pieces it can come to, whichever round is picked. */
    val mostPieces: Int
        get() = 2 + block.brackets.sumOf { bracket -> 1 + bracket.rounds.maxOf { it.matches.size } }
}

/**
 * [round] and the one after it, or the last two. Null when rounds are too long to be next to each
 * other: those are lists to scroll through, and lazy.
 */
internal fun EventBracketBlock.pairFrom(round: Int): Pair<Int, Int>? {
    val isSmall = brackets.all { bracket -> bracket.rounds.all { it.matches.size <= 8 } }
    if (roundTitles.size < 2 || !isSmall) return null
    val first = minOf(round, roundTitles.lastIndex - 1)
    return first to first + 1
}

/** From here on, each of two rounds gets as much room as a list has in the narrowest pane. */
private val TwoRoundsWidth = 640.dp

@Composable
internal fun showsTwoRounds() = LocalPane.current.width >= TwoRoundsWidth && !Flank.isLargeText

/**
 * One round at a time, because a whole bracket never fits a phone. A wide page shows the one
 * after it too.
 */
internal fun SectionPieces.bracket(shown: ShownBracket, list: String) {
    val block = shown.block
    val name = "bracket ${block.id}"
    val gap = partGap()
    val first = all.size
    piece(name, "title") { modifier ->
        SectionTitle(block.title, modifier.gutter().padding(top = gap, bottom = 8.dp).appearIn(first, list))
    }
    if (block.roundTitles.size > 1) {
        piece("$name rounds", "rounds") { modifier ->
            ChipPicker("Round", block.roundTitles.indices.toList(), shown.round, shown.onRound, modifier.appearIn(first + 1, list)) {
                Text(block.roundTitles[it])
            }
        }
    }
    for (bracket in block.brackets) {
        if (block.brackets.size > 1) {
            piece("$name ${bracket.number}", "bracket") { modifier ->
                Text(
                    "Bracket ${bracket.number}",
                    modifier.gutter().padding(top = 14.dp).semantics { heading() },
                    style = Type.subheadline.semibold,
                    color = Flank.colors.inkSoft,
                )
            }
        }
        val pair = shown.pair
        if (pair != null) {
            piece("$name ${bracket.number} ${pair.first}", "two rounds") { modifier ->
                TwoRounds(
                    bracket.rounds[pair.first],
                    bracket.rounds[pair.second],
                    modifier.gutter().slidesIn(shown.course).appearIn(first + 2, list),
                )
            }
            continue
        }
        bracket.rounds[shown.round].matches.forEachIndexed { index, match ->
            // By place, not by match: the same one can be listed in two brackets.
            piece("$name ${bracket.number} ${shown.round} $index", "bracket match") { modifier ->
                BracketMatch(match, modifier.gutter().slidesIn(shown.course).appearIn(first + 2 + index, list))
            }
        }
    }
}

/** Two rounds next to each other, with each match between the two its teams came from. */
@Composable
private fun TwoRounds(left: EventBracketBlock.Round, right: EventBracketBlock.Round, modifier: Modifier) {
    // Wide enough apart for the highlight around a pressed row.
    Row(modifier.fillMaxWidth().padding(top = 10.dp).height(IntrinsicSize.Max), Arrangement.spacedBy(20.dp)) {
        for (round in listOf(left, right)) {
            Column(Modifier.weight(1f)) {
                Text(
                    round.title,
                    Modifier.semantics { heading() },
                    style = Type.footnote.medium,
                    color = Flank.colors.inkSoft,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.SpaceAround) {
                    for (match in round.matches) BracketMatch(match, Modifier)
                }
            }
        }
    }
}

/** A bracket match in the shape of every other match, with its day on the grey line. */
@Composable
private fun BracketMatch(match: V3EventMatch, modifier: Modifier) {
    val open = LocalOpen.current
    val reading = LocalDateReading.current
    // Brackets are hidden as a whole, so the result of one that is on screen was asked for.
    MatchRowLabel(
        remember(match) { MatchFacts(match) },
        modifier.pressable(Press.Row, label = "Open the match") { open(Page.Match(match.id)) },
        note = match.note(LocalNow.current.value, reading.zone, reading.locale),
    )
}
