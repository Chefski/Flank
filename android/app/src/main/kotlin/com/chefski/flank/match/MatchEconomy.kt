package com.chefski.flank.match

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chefski.flank.data.facts.BuyKind
import com.chefski.flank.data.facts.MatchBoard
import com.chefski.flank.design.Flank
import com.chefski.flank.design.ProgressBar
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.gutter
import com.chefski.flank.design.medium
import com.chefski.flank.design.rememberSwitchCourse
import com.chefski.flank.design.semibold
import com.chefski.flank.design.slidesIn
import com.chefski.flank.design.tabular

/** What each team did with its money: for every kind of buy, how many of those rounds it won. */
@Composable
internal fun MatchEconomy(board: MatchBoard, mapId: Int?, onMap: (Int?) -> Unit) {
    val games = remember(board) { board.gamesWithEconomy }
    val game = games.firstOrNull { it.id == mapId } ?: games.singleOrNull()
    val kinds = remember(board, game) { BuyKind.of(board, game?.id) }
    Column(Modifier.fillMaxWidth().gutter(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (games.size > 1) MapPicker(board, games, game?.id, onSelect = onMap)
        Column(
            Modifier.slidesIn(rememberSwitchCourse(game?.id, listOf(null) + games.map { it.id })),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Text("Rounds won, by how much was spent on them", style = Type.subheadline, color = Flank.colors.inkSoft)

            // As wide as the longer name, so the bars of every kind are equally long and can
            // be compared.
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val nameWidth = remember(board, density) {
                val widest = (0..1).maxOf { measurer.measure(board.shortName(it), Type.subheadline.medium, maxLines = 1).size.width }
                with(density) { widest.toDp() + 1.dp }.coerceAtMost(110.dp)
            }
            for (kind in kinds) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(kind.title, Modifier.semantics { heading() }, style = Type.body.bold)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        kind.sides.forEachIndexed { position, side -> SideLine(board, side, position, nameWidth) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SideLine(board: MatchBoard, side: BuyKind.Side, position: Int, nameWidth: Dp) {
    val words = side.text
    val bar = @Composable { modifier: Modifier ->
        ProgressBar(side.share.toDouble(), modifier, MatchTint.of(position))
    }
    val valueColor = if ((side.rounds ?: 0) > 0) Flank.colors.ink else Flank.colors.inkSoft
    val merged = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "${board.name(position)}, $words" }
    if (Flank.isLargeText) {
        Column(merged, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Text(board.shortName(position), style = Type.subheadline.medium)
                Text(words, style = Type.subheadline.semibold.tabular, color = valueColor)
            }
            bar(Modifier)
        }
    } else {
        Row(merged, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(
                board.shortName(position), Modifier.width(nameWidth), style = Type.subheadline.medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            bar(Modifier.weight(1f))
            // Fits "17 of 29".
            Text(
                words, Modifier.widthIn(min = 62.dp), style = Type.subheadline.semibold.tabular, color = valueColor, textAlign = TextAlign.End,
            )
        }
    }
}
