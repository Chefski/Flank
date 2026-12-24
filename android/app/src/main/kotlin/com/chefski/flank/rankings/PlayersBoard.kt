package com.chefski.flank.rankings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.chefski.flank.data.facts.AgentNames
import com.chefski.flank.data.model.PlayerStats
import com.chefski.flank.data.model.StatsPeriod
import com.chefski.flank.data.model.StatsRegion
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.StatsState
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.InfoList
import com.chefski.flank.design.InfoRow
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.LocalTray
import com.chefski.flank.design.OptionRow
import com.chefski.flank.design.PillButton
import com.chefski.flank.design.Press
import com.chefski.flank.design.SavedDataNotice
import com.chefski.flank.design.SelectButton
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.StatGrid
import com.chefski.flank.design.StatTile
import com.chefski.flank.design.SwitchCourse
import com.chefski.flank.design.Tray
import com.chefski.flank.design.Type
import com.chefski.flank.design.appearIn
import com.chefski.flank.design.gutter
import com.chefski.flank.design.medium
import com.chefski.flank.design.pressable
import com.chefski.flank.design.slidesIn
import com.chefski.flank.match.AgentIcon
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page

// MARK: Filters

/** Which players, over how long, and what the numbers below are. */
@Composable
internal fun PlayerFilters(choice: RankingsChoice, onChoice: (RankingsChoice) -> Unit, course: SwitchCourse) {
    var isChoosingRegion by remember { mutableStateOf(false) }
    var isChoosingPeriod by remember { mutableStateOf(false) }
    FlowRow(
        Modifier.slidesIn(course).gutter().fillMaxWidth().heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        SelectButton(choice.playersRegion.title, "Region") { isChoosingRegion = true }
        SelectButton(choice.period.title, "Period") { isChoosingPeriod = true }
        // Over the column of numbers, which large text puts under the names instead.
        val isLarge = Flank.isLargeText
        Text(
            "Rating",
            if (isLarge) Modifier.fillMaxWidth() else Modifier.weight(1f),
            style = Type.subheadline.medium,
            color = Flank.colors.inkSoft,
            textAlign = if (isLarge) TextAlign.Start else TextAlign.End,
            maxLines = 1,
        )
    }
    Tray(isChoosingRegion, "Region", { isChoosingRegion = false }) {
        for (region in StatsRegion.entries) {
            OptionRow(region.title, region == choice.playersRegion) {
                onChoice(choice.copy(playersRegion = region))
                isChoosingRegion = false
            }
        }
    }
    Tray(isChoosingPeriod, "Period", { isChoosingPeriod = false }) {
        for (period in StatsPeriod.entries) {
            OptionRow(period.title, period == choice.period) {
                onChoice(choice.copy(period = period))
                isChoosingPeriod = false
            }
        }
    }
}

// MARK: Board

/**
 * Players and their rating, with every other number a tap away.
 *
 * @param list Tells one choice of filters from another, so that each makes an entrance of its own.
 */
internal fun LazyListScope.playersBoard(
    state: StatsState,
    list: String,
    course: SwitchCourse,
    onOpen: (PlayerStats) -> Unit,
    onRetry: () -> Unit,
) {
    val loadState = state.loadState
    if (loadState is ListLoadState.ShowingSaved) {
        item(key = "players saved") {
            SavedDataNotice(
                "stats", loadState.message, loadState.isOffline, Modifier.slidesIn(course).gutter().padding(vertical = 8.dp),
            )
        }
    }
    if (state.stats.isEmpty()) {
        item(key = "no players") {
            val modifier = Modifier.slidesIn(course).gutter()
            when (loadState) {
                ListLoadState.Idle, ListLoadState.Loading -> SkeletonRows(8, modifier = modifier)
                is ListLoadState.Failed -> FailureState("Stats unavailable", loadState.message, loadState.retryable, modifier, onRetry)
                else -> EmptyState(Illustration.Chart, "No player stats", modifier, message = "Try another region or period.")
            }
        }
        return
    }
    // The list can't hold two rows with the same key, whatever the API sends.
    state.stats.distinctBy(PlayerStats::id).forEachIndexed { index, stats ->
        item(key = "player ${stats.id}", contentType = "player") {
            PlayerStatsRow(stats, Modifier.slidesIn(course).gutter().appearIn(index, list)) { onOpen(stats) }
        }
    }
}

/** A player on the board: the agent they play most, who they are, their rating. */
@Composable
private fun PlayerStatsRow(stats: PlayerStats, modifier: Modifier, onOpen: () -> Unit) {
    ListRow(
        stats.player,
        modifier.pressable(Press.Row, label = "Show all their stats", onClick = onOpen).clearAndSetSemantics {
            contentDescription = stats.accessibilitySummary
        },
        subtitle = stats.team,
        leading = { AgentIcon(stats.agents.firstOrNull()) },
        trailing = { Text(shown(stats.rating)) },
    )
}

// MARK: One player

/** Everything VLR.GG lists for a player, and the way to their page when they have one. */
@Composable
internal fun PlayerStatsDetails(stats: PlayerStats) {
    val tray = LocalTray.current
    val open = LocalOpen.current
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stats.team ?: "No team", style = Type.body.medium, color = Flank.colors.inkSoft)
            if (stats.agents.isNotEmpty()) Agents(stats.agents)
        }
        StatGrid {
            StatTile(shown(stats.rating), "Rating")
            StatTile(shown(stats.killDeaths), "K/D")
            StatTile(shown(stats.averageCombatScore), "Combat score")
        }
        InfoList {
            InfoRow("Damage per round", shown(stats.averageDamagePerRound))
            InfoRow("Headshots", shown(stats.headshotPercentage))
            InfoRow("Clutches won", shown(stats.clutchSuccessPercentage))
            InfoRow("KAST", shown(stats.killAssistsSurvivedTraded))
            InfoRow("Kills per round", shown(stats.killsPerRound))
            InfoRow("Assists per round", shown(stats.assistsPerRound))
            InfoRow("First kills per round", shown(stats.firstKillsPerRound))
            InfoRow("First deaths per round", shown(stats.firstDeathsPerRound))
            InfoRow("Rounds played", shown(stats.roundsPlayed))
        }
        stats.numericId?.let { id ->
            PillButton("See player") {
                tray?.dismiss()
                open(Page.Player(id, stats.player))
            }
        }
    }
}

@Composable
private fun Agents(agents: List<String>) {
    val spoken = remember(agents) { "Plays " + agents.joinToString(", ", transform = AgentNames::displayName) }
    Row(Modifier.clearAndSetSemantics { contentDescription = spoken }, Arrangement.spacedBy(6.dp)) {
        for (agent in agents) AgentIcon(agent, size = 36.dp)
    }
}

private fun shown(number: String) = number.nilIfBlank() ?: "–"
