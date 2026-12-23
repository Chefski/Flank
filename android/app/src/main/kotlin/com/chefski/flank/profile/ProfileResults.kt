package com.chefski.flank.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chefski.flank.data.facts.EventNameFormatter
import com.chefski.flank.data.facts.FlankDates
import com.chefski.flank.data.facts.MatchOutcome
import com.chefski.flank.data.facts.day
import com.chefski.flank.data.facts.details
import com.chefski.flank.data.facts.eventLine
import com.chefski.flank.data.facts.opponentLogo
import com.chefski.flank.data.facts.opponentName
import com.chefski.flank.data.facts.outcome
import com.chefski.flank.data.facts.resultText
import com.chefski.flank.data.facts.shortPlacement
import com.chefski.flank.data.facts.stage
import com.chefski.flank.data.facts.support
import com.chefski.flank.data.facts.year
import com.chefski.flank.data.model.V2EventPlacement
import com.chefski.flank.data.model.V2ProfileMatch
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.prefs.SpoilerState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.InfoList
import com.chefski.flank.design.InfoRow
import com.chefski.flank.design.ItemTray
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalNow
import com.chefski.flank.design.LogoMark
import com.chefski.flank.design.Press
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pressable
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page

// How a team or player did: their latest matches and their events.

// MARK: Finished matches

private const val MatchesAtFirst = 5

/** Recent matches from the side of the team or player whose page this is. */
internal fun LazyListScope.recentMatches(
    matches: List<V2ProfileMatch>,
    spoilers: SpoilerState,
    reveals: ProfileReveals,
    expansion: Expansion,
    gap: Dp,
    modifier: Modifier = Modifier,
) {
    val reveal = reveals.matches
    part("matches title", modifier.gutter().padding(top = gap, bottom = 4.dp)) {
        ResultsTitle(
            "Recent matches",
            onShowResults = if (reveal.hidesAny(matches, spoilers)) ({ reveals.matches = reveal.shown(spoilers) }) else null,
        )
    }
    if (matches.isEmpty()) {
        part("no matches", modifier.gutter()) { NothingListed("No recent matches.") }
        return
    }
    val all = matches.distinctBy { it.matchId }
    for (match in if (expansion.isOpen) all else all.take(MatchesAtFirst)) {
        part("match ${match.matchId}", modifier.gutter(), contentType = "match") {
            FinishedMatchRow(match, hidesResult = reveal.hidesAny(listOf(match), spoilers))
        }
    }
    if (all.size > MatchesAtFirst) expansionButton("matches", expansion, all.size, all.size - MatchesAtFirst, modifier)
}

@Composable
private fun FinishedMatchRow(match: V2ProfileMatch, hidesResult: Boolean) {
    val open = LocalOpen.current
    val reading = LocalDateReading.current
    val now = LocalNow.current.value
    val spoken = listOfNotNull(
        "${match.team1.name} versus ${match.opponentName}",
        if (hidesResult) "result hidden" else match.resultText,
        match.eventLine,
        match.day?.let { FlankDates.recentDay(it, now, reading.zone, reading.locale) },
    ).joinToString(", ")
    val id = match.numericId
    val link = if (id == null) Modifier else Modifier.pressable(Press.Row, label = "Open the match") { open(Page.Match(id)) }
    ListRow(
        match.opponentName,
        link.clearAndSetSemantics { contentDescription = spoken },
        subtitle = match.details(now, reading.zone, reading.locale),
        leading = { LogoMark(match.opponentLogo, match.opponentName, ListRowMetrics.visual) },
        trailing = {
            if (hidesResult) {
                HiddenResultMark()
            } else {
                Text(match.resultText, color = if (match.outcome == MatchOutcome.Lost) Flank.colors.inkSoft else Flank.colors.ink)
            }
        },
    )
}

// MARK: Events

private const val EventsListed = 4

/** How the team or player placed in recent events. The rest of what VLR.GG says is in a tray. */
@Composable
internal fun EventResults(placements: List<V2EventPlacement>, spoilers: SpoilerState, reveals: ProfileReveals) {
    var opened by remember { mutableStateOf<V2EventPlacement?>(null) }
    val isHidden = reveals.events.hidesResults(spoilers) && placements.isNotEmpty()
    Column {
        ResultsTitle(
            "Events",
            onShowResults = if (isHidden) ({ reveals.events = reveals.events.shown(spoilers) }) else null,
        )
        Column(Modifier.padding(top = 4.dp)) {
            if (placements.isEmpty()) NothingListed("No event results yet.")
            for (placement in placements.take(EventsListed)) {
                ListRow(
                    EventNameFormatter.cardName(placement.event),
                    Modifier.pressable(Press.Row, label = if (isHidden) "Show the result" else "Show the details") { opened = placement },
                    // The prize gives the place away.
                    subtitle = if (isHidden) placement.year else placement.support,
                    trailing = { if (isHidden) HiddenResultMark() else Text(placement.shortPlacement ?: "–") },
                )
            }
        }
    }
    ItemTray(opened, { "Event result" }, { opened = null }) { EventResult(it) }
}

@Composable
private fun EventResult(placement: V2EventPlacement) {
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(placement.event, style = Type.title2.bold, color = Flank.colors.ink)
        InfoList {
            InfoRow("Placed", placement.shortPlacement ?: "–")
            placement.stage?.let { InfoRow("Stage", it) }
            placement.prize.nilIfBlank()?.let { InfoRow("Prize", it) }
            placement.team.nilIfBlank()?.let { InfoRow("Team", it) }
            placement.date.nilIfBlank()?.let { InfoRow("When", it) }
        }
    }
}
