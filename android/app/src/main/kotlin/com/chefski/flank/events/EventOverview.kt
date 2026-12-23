package com.chefski.flank.events

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chefski.flank.data.facts.EventMatches
import com.chefski.flank.data.facts.EventPlacements
import com.chefski.flank.data.facts.EventPrizePool
import com.chefski.flank.data.model.V3EventDetail
import com.chefski.flank.data.model.V3EventPrize
import com.chefski.flank.data.model.V3EventTeam
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.InfoRow
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalPane
import com.chefski.flank.design.LocalReduceMotion
import com.chefski.flank.design.LogoMark
import com.chefski.flank.design.MatchCardColor
import com.chefski.flank.design.Motion
import com.chefski.flank.design.Press
import com.chefski.flank.design.Radius
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SmallPillButton
import com.chefski.flank.design.Space
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.gutter
import com.chefski.flank.design.rememberLogoAnalysis
import com.chefski.flank.design.semibold
import com.chefski.flank.design.tabular
import com.chefski.flank.match.MatchCardDeck
import com.chefski.flank.match.MatchCardSkeleton
import com.chefski.flank.match.MatchSide
import com.chefski.flank.match.TeamMark

/** Placements shown before "Show all". */
private const val CollapsedPlacements = 8

/** The event at a glance: what is on or next, who won what, and who takes part. */
@Composable
internal fun EventOverview(
    detail: V3EventDetail,
    matches: List<V3Match>,
    isLoadingMatches: Boolean,
    hidesTeams: Boolean,
    onShowTeams: () -> Unit,
    onAllMatches: () -> Unit,
    onQualification: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zone = LocalDateReading.current.zone
    val soon = remember(matches, zone) { EventMatches.of(matches, zone) }
    val placements = remember(detail, hidesTeams) { EventPlacements.of(detail, hidesTeams) }
    val shownMatches = soon.live + soon.next
    val isEmpty = shownMatches.isEmpty() && placements.all.isEmpty() && detail.teams.isEmpty()
    val reduceMotion = LocalReduceMotion.current

    Column(modifier.fillMaxWidth().gutter()) {
        // The matches load after the rest, which makes way for them.
        AnimatedVisibility(shownMatches.isNotEmpty(), enter = Motion.makingWayIn(reduceMotion), exit = Motion.makingWayOut(reduceMotion)) {
            Column(Modifier.padding(bottom = Space.section), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                SectionTitle(soon.title) { SectionAction("All matches", onClick = onAllMatches) }
                MatchCardDeck(shownMatches)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.section)) {
            if (placements.all.isNotEmpty()) {
                Placements(
                    placements,
                    // While there is still something to play, the matches are the bold thing here.
                    celebratesWinner = shownMatches.isEmpty(),
                    onShowTeams = onShowTeams.takeIf { hidesTeams && detail.prizes.any { it.team != null } },
                )
            }
            if (detail.teams.isNotEmpty()) Teams(detail.teams, onQualification)
            if (isEmpty && isLoadingMatches) {
                MatchCardSkeleton()
            } else if (isEmpty) {
                EmptyState(
                    Illustration.Trophy,
                    "No event details yet",
                    message = "VLR.GG hasn’t listed prizes or teams for this event.",
                )
            }
            About(detail)
        }
    }
}

// MARK: Placements

/** @param onShowTeams Set while the teams behind the placements are hidden. */
@Composable
private fun Placements(placements: EventPlacements, celebratesWinner: Boolean, onShowTeams: (() -> Unit)?) {
    val reduceMotion = LocalReduceMotion.current
    var showsAll by rememberSaveable { mutableStateOf(false) }
    val winner = placements.winner.takeIf { celebratesWinner }
    val rest = if (winner == null) placements.all else placements.all.drop(1)

    Column {
        SectionTitle("Placements", Modifier.padding(bottom = if (winner == null) 4.dp else 14.dp)) {
            if (onShowTeams != null) SectionAction("Show teams", onClick = onShowTeams)
        }
        if (winner != null) WinnerCard(winner, Modifier.padding(bottom = 8.dp).opensTeam(winner.team, Press.Card))
        for (prize in rest.take(CollapsedPlacements)) PlacementRow(prize)
        if (rest.size > CollapsedPlacements) {
            AnimatedVisibility(showsAll, enter = Motion.makingWayIn(reduceMotion), exit = Motion.makingWayOut(reduceMotion)) {
                Column { for (prize in rest.drop(CollapsedPlacements)) PlacementRow(prize) }
            }
            SmallPillButton(if (showsAll) "Show fewer" else "Show all ${rest.size}", Modifier.padding(top = 2.dp)) {
                showsAll = !showsAll
            }
        }
    }
}

@Composable
private fun PlacementRow(prize: V3EventPrize) {
    val team = prize.team
    ListRow(
        team?.name ?: prize.placement,
        Modifier.opensTeam(team),
        subtitle = if (team == null) null else prize.placement,
        leading = { TeamMark(MatchSide(team, matchId = null, position = 0), ListRowMetrics.visual) },
        trailing = prize.prize.displayText?.let { amount -> { Text(amount) } },
    )
}

/**
 * First place on a flat card in the winner's colour: the one bold thing on the page of an event
 * that is over.
 */
@Composable
private fun WinnerCard(prize: V3EventPrize, modifier: Modifier = Modifier) {
    val team = prize.team
    val name = team?.name.orEmpty()
    val color = MatchCardColor.fill(rememberLogoAnalysis(team?.image?.preferred(isDark = true))?.colors)
    val fill by animateColorAsState(color ?: MatchCardColor.neutral(Flank.colors.isDark), Motion.settle(), label = "winner")
    val card = modifier
        .fillMaxWidth()
        .background(fill, RoundedCornerShape(Radius.large))
        .padding(20.dp)
        .semantics(mergeDescendants = true) {}
    val mark = @Composable { LogoMark(team?.image?.preferred(isDark = false), name, 60.dp, isOnColor = true) }
    val amount = prize.prize.displayText
    if (Flank.isLargeText) {
        Column(card, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            mark()
            WinnerName(name, amount)
        }
    } else {
        Row(card, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            mark()
            // Next to the amount, a narrow page would leave too little for the name.
            val hasRoom = LocalPane.current.width >= 380.dp
            WinnerName(name, amount.takeUnless { hasRoom }, Modifier.weight(1f))
            if (hasRoom && amount != null) WinnerAmount(amount)
        }
    }
}

/** @param amount Goes under the name when there is one. */
@Composable
private fun WinnerName(name: String, amount: String?, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Winner", style = Type.subheadline.semibold, color = Color.White)
        Text(
            name,
            style = Type.title2.bold,
            color = Color.White,
            maxLines = nameLines(name),
            overflow = TextOverflow.Ellipsis,
            autoSize = nameSize(name, Type.title2, smallest = 14.sp),
        )
        if (amount != null) WinnerAmount(amount)
    }
}

@Composable
private fun WinnerAmount(amount: String) {
    Text(amount, style = Type.title3.bold.tabular, color = Color.White, maxLines = 1, softWrap = false)
}

// MARK: Teams

@Composable
private fun Teams(teams: List<V3EventTeam>, onQualification: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionTitle("Teams") {
            if (teams.any { it.qualification.nilIfBlank() != null }) SectionAction("How they qualified", onClick = onQualification)
        }
        TokenGrid(minimumWidth = 74.dp) {
            for (entry in teams) TeamToken(entry.team, Modifier.opensTeam(entry.team, Press.Card))
        }
    }
}

/** As many equal columns as fit, with every row as tall as it needs to be. */
@Composable
private fun TokenGrid(minimumWidth: Dp, content: @Composable () -> Unit) {
    val scaled = minimumWidth * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val rowGap = 18.dp.roundToPx()
        val columns = ((constraints.maxWidth + gap) / (scaled.roundToPx() + gap)).coerceAtLeast(1)
        val width = (constraints.maxWidth - gap * (columns - 1)) / columns
        val rows = measurables.map { it.measure(Constraints.fixedWidth(width)) }.chunked(columns)
        val height = rows.sumOf { row -> row.maxOf { it.height } } + rowGap * (rows.size - 1).coerceAtLeast(0)
        layout(constraints.maxWidth, height) {
            var y = 0
            for (row in rows) {
                row.forEachIndexed { index, token -> token.placeRelative(index * (width + gap), y) }
                y += row.maxOf { it.height } + rowGap
            }
        }
    }
}

/** Which qualifier or invitation brought each team here. */
@Composable
internal fun QualificationList(teams: List<V3EventTeam>) {
    for (entry in teams) {
        ListRow(
            entry.team.name,
            subtitle = entry.qualification,
            leading = { TeamMark(MatchSide(entry.team, matchId = null, position = 0), ListRowMetrics.visual) },
        )
    }
}

// MARK: About

@Composable
private fun About(detail: V3EventDetail) {
    val subtitle = detail.subtitle.nilIfBlank()
    val series = detail.series.nilIfBlank()?.takeUnless { it == detail.name }
    // In its own currency, as the header only has room for the dollars.
    val prize = detail.prize.displayText?.takeIf(EventPrizePool::hasConversion)
    if (subtitle == null && series == null && prize == null) return
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionTitle("About")
        if (subtitle != null) Text(subtitle, style = Type.callout, color = Flank.colors.inkSoft)
        if (series != null) InfoRow("Series", series)
        if (prize != null) InfoRow("Prize pool", prize)
    }
}
