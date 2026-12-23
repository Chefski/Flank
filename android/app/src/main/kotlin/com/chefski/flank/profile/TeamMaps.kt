package com.chefski.flank.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.chefski.flank.data.facts.FlankNumbers
import com.chefski.flank.data.facts.TeamMapsSummary
import com.chefski.flank.data.facts.accessibilityLabel
import com.chefski.flank.data.facts.attackRoundRate
import com.chefski.flank.data.facts.defenseRoundRate
import com.chefski.flank.data.facts.played
import com.chefski.flank.data.facts.record
import com.chefski.flank.data.facts.winRate
import com.chefski.flank.data.model.V2TeamMapStat
import com.chefski.flank.data.store.TeamMapStatsRange
import com.chefski.flank.data.store.TeamSectionState
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.ItemTray
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.OptionRow
import com.chefski.flank.design.Press
import com.chefski.flank.design.ProgressBar
import com.chefski.flank.design.SelectButton
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.SkeletonTiles
import com.chefski.flank.design.Space
import com.chefski.flank.design.StatGrid
import com.chefski.flank.design.StatTile
import com.chefski.flank.design.Tray
import com.chefski.flank.design.Type
import com.chefski.flank.design.gutter
import com.chefski.flank.design.medium
import com.chefski.flank.design.pressable
import com.chefski.flank.design.semibold
import com.chefski.flank.design.tabular

/**
 * How a team does on each map: one bar per map, sides and rounds a tap away.
 *
 * @param accent The team's colour, for the bars.
 */
internal fun LazyListScope.teamMaps(
    state: TeamSectionState<List<V2TeamMapStat>>,
    range: TeamMapStatsRange,
    accent: Color,
    modifier: Modifier,
    onRange: (TeamMapStatsRange) -> Unit,
    onRetry: () -> Unit,
) {
    // The button above the maps brings some room of its own.
    part("maps period", modifier.gutter().padding(top = SectionTop - 2.dp, bottom = 6.dp)) {
        Period(range, (state as? TeamSectionState.Loaded)?.value, onRange)
    }
    loadedSection("maps ${range.name}", state, "Map stats unavailable", modifier, onRetry, skeleton = { MapsSkeleton() }) { stats ->
        // One item: the game has about a dozen maps.
        part("maps ${range.name}", modifier.gutter(), holdsPage = true) { Maps(remember(stats) { TeamMapsSummary.of(stats) }, accent) }
    }
}

@Composable
private fun MapsSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SkeletonTiles(3)
        SkeletonRows(showsLeading = false)
    }
}

// MARK: Period

@Composable
private fun Period(range: TeamMapStatsRange, stats: List<V2TeamMapStat>?, onRange: (TeamMapStatsRange) -> Unit) {
    var isChoosing by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        SelectButton(range.title, "Period") { isChoosing = true }
        val count = stats?.sumOf { it.played } ?: 0
        if (count > 0) {
            Text(if (count == 1) "1 map" else "$count maps", style = Type.subheadline.medium.tabular, color = Flank.colors.inkSoft)
        }
    }
    Tray(isChoosing, "Period", { isChoosing = false }) {
        for (choice in TeamMapStatsRange.entries) {
            OptionRow(choice.title, choice == range) {
                onRange(choice)
                isChoosing = false
            }
        }
    }
}

// MARK: Maps

@Composable
private fun Maps(summary: TeamMapsSummary, accent: Color) {
    if (summary.maps.isEmpty()) {
        EmptyState(Illustration.Chart, "No maps in this period", message = "Try a longer one.")
        return
    }
    var opened by remember { mutableStateOf<V2TeamMapStat?>(null) }
    val locale = LocalDateReading.current.locale
    Column {
        StatGrid(Modifier.padding(bottom = 12.dp)) {
            StatTile(summary.record, "Record")
            summary.winRate?.let { StatTile(FlankNumbers.percent(it, locale), "Win rate") }
            summary.best?.let { StatTile(it.map, "Best map") }
        }
        for (stat in summary.maps) MapRow(stat, accent) { opened = stat }
    }
    ItemTray(opened, { it.map }, { opened = null }) { MapSides(it, accent) }
}

@Composable
private fun MapRow(stat: V2TeamMapStat, accent: Color, onOpen: () -> Unit) {
    val locale = LocalDateReading.current.locale
    val spoken = stat.accessibilityLabel(locale)
    Column(
        Modifier
            .fillMaxWidth()
            .pressable(Press.Row, label = "Show attack and defence", onClick = onOpen)
            .clearAndSetSemantics { contentDescription = spoken }
            .padding(vertical = Space.row),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MapName(stat, Modifier.weight(1f).alignByBaseline())
            stat.winRate?.let {
                Text(FlankNumbers.percent(it, locale), Modifier.alignByBaseline(), style = Type.body.semibold.tabular, color = Flank.colors.ink)
            }
        }
        stat.winRate?.let { ProgressBar(it, tint = accent, height = 10.dp) }
    }
}

/** The map and how often it was won and lost, under each other in very large text. */
@Composable
private fun MapName(stat: V2TeamMapStat, modifier: Modifier) {
    val name = @Composable { part: Modifier -> Text(stat.map, part, style = ListRowMetrics.titleStyle, color = Flank.colors.ink) }
    val record = @Composable { part: Modifier ->
        Text(stat.record, part, style = ListRowMetrics.subtitleStyle.tabular, color = Flank.colors.inkSoft)
    }
    if (Flank.isLargeText) {
        Column(modifier) {
            name(Modifier)
            record(Modifier)
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            name(Modifier.alignByBaseline())
            record(Modifier.alignByBaseline())
        }
    }
}

// MARK: One map

/** One map in full: results, then how the team does on each side. */
@Composable
private fun MapSides(stat: V2TeamMapStat, accent: Color) {
    val locale = LocalDateReading.current.locale
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        StatGrid {
            StatTile("${stat.played}", "Played")
            StatTile(stat.record, "Record")
            stat.winRate?.let { StatTile(FlankNumbers.percent(it, locale), "Win rate") }
        }
        stat.attackRoundRate?.let { Side("Attack rounds won", it, stat.attackFirst, accent) }
        stat.defenseRoundRate?.let { Side("Defence rounds won", it, stat.defenseFirst, accent) }
    }
}

@Composable
private fun Side(title: String, rate: Double, starts: Int?, accent: Color) {
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.weight(1f).alignByBaseline(), style = Type.body.semibold, color = Flank.colors.ink)
            Text(
                FlankNumbers.percent(rate, LocalDateReading.current.locale),
                Modifier.alignByBaseline(),
                style = Type.body.semibold.tabular,
                color = Flank.colors.ink,
            )
        }
        ProgressBar(rate, Modifier.clearAndSetSemantics {}, tint = accent)
        if (starts != null && starts > 0) {
            Text(
                "Started on this side ${if (starts == 1) "once" else "$starts times"}",
                style = Type.subheadline,
                color = Flank.colors.inkSoft,
            )
        }
    }
}
