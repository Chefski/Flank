package com.chefski.flank.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.chefski.flank.data.facts.AgentNames
import com.chefski.flank.data.model.V2PlayerAgentStat
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.design.Flank
import com.chefski.flank.design.ItemTray
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.Press
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.StatGrid
import com.chefski.flank.design.StatTile
import com.chefski.flank.design.Type
import com.chefski.flank.design.medium
import com.chefski.flank.design.pressable
import com.chefski.flank.match.AgentIcon

private const val AgentsListed = 5

/** The agents a player has used lately, most played first. A tap shows the rest of the numbers for one. */
@Composable
internal fun PlayerAgents(stats: List<V2PlayerAgentStat>) {
    var opened by remember { mutableStateOf<V2PlayerAgentStat?>(null) }
    Column {
        SectionTitle("Agents", Modifier.padding(bottom = 4.dp), value = if (stats.isEmpty()) null else "Rating, last 90 days")
        if (stats.isEmpty()) NothingListed("No maps in the last 90 days.")
        for (stat in stats.take(AgentsListed)) {
            ListRow(
                AgentNames.displayName(stat.agent),
                Modifier.pressable(Press.Row, label = "Show more stats") { opened = stat },
                subtitle = stat.share,
                leading = { AgentIcon(stat.agent) },
                trailing = { Text(stat.rating.orDash()) },
            )
        }
    }
    ItemTray(opened, { AgentNames.displayName(it.agent) }, { opened = null }) { AgentNumbers(it) }
}

@Composable
private fun AgentNumbers(stat: V2PlayerAgentStat) {
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            AgentIcon(stat.agent, size = 56.dp)
            stat.share?.let { Text(it, style = Type.body.medium, color = Flank.colors.inkSoft) }
        }
        StatGrid {
            StatTile(stat.rating.orDash(), "Rating")
            StatTile(stat.killDeathRatio.orDash(), "K/D")
            StatTile(stat.averageCombatScore.orDash(), "Combat score")
            StatTile(stat.averageDamagePerRound.orDash(), "Damage per round")
        }
    }
}

private fun String?.orDash() = nilIfBlank() ?: "–"
