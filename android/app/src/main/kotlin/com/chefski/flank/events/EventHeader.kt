package com.chefski.flank.events

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.chefski.flank.data.facts.EventPrizePool
import com.chefski.flank.data.facts.teamsLabel
import com.chefski.flank.data.facts.whenAndWhere
import com.chefski.flank.data.model.V3EventDetail
import com.chefski.flank.design.EventMark
import com.chefski.flank.design.Flank
import com.chefski.flank.design.SkeletonGroup
import com.chefski.flank.design.SkeletonLine
import com.chefski.flank.design.SkeletonTiles
import com.chefski.flank.design.StatGrid
import com.chefski.flank.design.StatTile
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.gutter

/** The top of an event's page: logo, name, when and where, and what is at stake. */
@Composable
internal fun EventHeader(name: String, logo: String?, detail: V3EventDetail?, isLoading: Boolean) {
    Column(
        Modifier.fillMaxWidth().gutter().padding(top = 8.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        EventMark(logo, size = 72.dp)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, Modifier.semantics { heading() }, style = Type.title.bold, color = Flank.colors.ink)
            if (isLoading && detail == null) {
                SkeletonGroup { SkeletonLine(220.dp, style = Type.callout) }
            } else {
                detail?.whenAndWhere?.let { Text(it, style = Type.callout, color = Flank.colors.inkSoft) }
            }
        }
        val prize = detail?.prize?.displayText
        if (detail == null) {
            if (isLoading) SkeletonTiles(2)
        } else if (prize != null && detail.teams.isNotEmpty()) {
            StatGrid {
                StatTile(EventPrizePool.short(prize), "Prize pool")
                StatTile("${detail.teams.size}", detail.teamsLabel)
            }
        }
    }
}
