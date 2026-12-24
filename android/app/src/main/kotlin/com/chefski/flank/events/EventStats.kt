package com.chefski.flank.events

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chefski.flank.data.facts.AgentNames
import com.chefski.flank.data.facts.EventStatSort
import com.chefski.flank.data.facts.FlankNumbers
import com.chefski.flank.data.facts.PlayerLine
import com.chefski.flank.data.facts.accessibilityLabel
import com.chefski.flank.data.facts.countryFlag
import com.chefski.flank.data.model.V3EventPlayerStats
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.InfoList
import com.chefski.flank.design.InfoRow
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalTray
import com.chefski.flank.design.OptionRow
import com.chefski.flank.design.PillButton
import com.chefski.flank.design.Press
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SelectButton
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.StatGrid
import com.chefski.flank.design.StatTile
import com.chefski.flank.design.SwitchCourse
import com.chefski.flank.design.Type
import com.chefski.flank.design.appearIn
import com.chefski.flank.design.bold
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pressable
import com.chefski.flank.design.semibold
import com.chefski.flank.design.tabular
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page

/**
 * The event's players by one stat at a time. A tap shows a player's other numbers.
 *
 * @param players Best first by [sort].
 */
internal fun LazyListScope.statsContent(
    players: List<V3EventPlayerStats>,
    state: ListLoadState,
    sort: EventStatSort,
    course: SwitchCourse,
    onSort: () -> Unit,
    onPlayer: (V3EventPlayerStats) -> Unit,
    onRetry: () -> Unit,
) {
    if (players.isEmpty()) {
        section("stats none", course) {
            piece("none") { modifier ->
                when (state) {
                    ListLoadState.Idle, ListLoadState.Loading -> SkeletonRows(6, modifier = modifier.gutter())
                    is ListLoadState.Failed ->
                        FailureState("Stats unavailable", state.message, state.retryable, modifier.gutter(), onRetry)
                    else -> EmptyState(
                        Illustration.Chart,
                        "No player stats yet",
                        modifier.gutter(),
                        message = "Stats appear once matches in this event have been played.",
                    )
                }
            }
        }
        return
    }
    section("stats", course, top = 10.dp) {
        piece("title") { modifier ->
            SectionTitle("${players.size} players", modifier.gutter()) { SelectButton(sort.title, "Sort by", onClick = onSort) }
        }
        players.forEachIndexed { index, player ->
            piece(player.id, "player") { modifier ->
                PlayerRow(index + 1, player, sort, modifier.gutter().appearIn(index, "stats")) { onPlayer(player) }
            }
        }
    }
}

@Composable
private fun PlayerRow(rank: Int, stats: V3EventPlayerStats, sort: EventStatSort, modifier: Modifier, onClick: () -> Unit) {
    val locale = LocalDateReading.current.locale
    ListRow(
        stats.player.name,
        modifier.pressable(Press.Row, label = "Show all stats", onClick = onClick).clearAndSetSemantics {
            contentDescription = stats.accessibilityLabel(rank, locale)
        },
        subtitle = listOfNotNull(stats.organization.nilIfBlank(), countryFlag(stats.countryCode)).joinToString("  "),
        leading = {
            Box(Modifier.size(ListRowMetrics.visual).background(Flank.controlFill, CircleShape), contentAlignment = Alignment.Center) {
                Text(
                    "$rank",
                    Modifier.padding(horizontal = 6.dp),
                    style = Type.body.semibold.tabular,
                    color = Flank.colors.inkSoft,
                    maxLines = 1,
                    softWrap = false,
                    autoSize = TextAutoSize.StepBased(8.sp, Type.body.fontSize),
                )
            }
        },
        trailing = { Text(sort.formatted(stats, locale), style = Type.title3.bold.tabular) },
    )
}

@Composable
internal fun SortOptions(selection: EventStatSort, onSelect: (EventStatSort) -> Unit) {
    for (option in EventStatSort.entries) {
        OptionRow(option.title, option == selection, subtitle = option.explanation) { onSelect(option) }
    }
}

/** The tray behind a player: everything VLR.GG counts, the headline numbers first. */
@Composable
internal fun PlayerFacts(stats: V3EventPlayerStats) {
    val locale = LocalDateReading.current.locale
    val tray = LocalTray.current
    val open = LocalOpen.current
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        StatGrid {
            for (option in EventStatSort.entries) {
                if (option.value(stats) != null) StatTile(option.formatted(stats, locale), option.title)
            }
        }
        InfoList {
            stats.organization.nilIfBlank()?.let { InfoRow("Team", it) }
            stats.mapsPlayed?.let { InfoRow("Maps played", FlankNumbers.whole(it, locale)) }
            PairRow("Deaths and assists", stats.deaths, stats.assists)
            PairRow("First kills and deaths", stats.firstKills, stats.firstDeaths)
            stats.headshotPercent?.let { InfoRow("Headshots", PlayerLine.percent(it, locale)) }
            stats.clutchSuccessPercent?.let { InfoRow("Clutches won", PlayerLine.percent(it, locale)) }
            stats.agents.joinToString(", ") { AgentNames.displayName(it.agent) }.nilIfBlank()?.let { InfoRow("Agents", it) }
        }
        stats.player.id?.let { id ->
            PillButton("Open player") {
                tray?.dismiss()
                open(Page.Player(id, stats.player.name))
            }
        }
    }
}

@Composable
private fun PairRow(label: String, first: Int?, second: Int?) {
    if (first != null && second != null) InfoRow(label, "$first / $second")
}
