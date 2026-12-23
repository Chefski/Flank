package com.chefski.flank.events

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chefski.flank.data.facts.EventNameFormatter
import com.chefski.flank.data.facts.accessibilityLabel
import com.chefski.flank.data.facts.subtitle
import com.chefski.flank.data.model.V3EventSummary
import com.chefski.flank.design.EventMark
import com.chefski.flank.design.Flank
import com.chefski.flank.design.ListRowFrame
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LiveDot
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.OpenMark
import com.chefski.flank.design.Press
import com.chefski.flank.design.pressable
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.LocalPageBeside
import com.chefski.flank.nav.Page

/**
 * An event in a list: its name, when it runs, and either that it is live or what there is to
 * win. Opens the event page, which has the full name and the rest.
 */
@Composable
fun EventRow(event: V3EventSummary, modifier: Modifier = Modifier, isLive: Boolean = false) {
    val open = LocalOpen.current
    val logo = event.image.preferred(Flank.colors.isDark)
    val page = Page.Event(event.id, event.name, logo)
    val spoken = event.accessibilityLabel(isLive, LocalDateReading.current.locale)
    val prize = event.prize.displayText
    val value: (@Composable () -> Unit)? = when {
        isLive -> {
            { EventLiveLabel() }
        }
        prize != null -> {
            { Text(prize, maxLines = 1) }
        }
        else -> null
    }
    Box(modifier) {
        OpenMark(LocalPageBeside.current?.id == page.id) {
            ListRowFrame(
                Modifier.pressable(Press.Row, label = "Open the event") { open(page) }.clearAndSetSemantics { contentDescription = spoken },
                leading = { EventMark(logo) },
                trailing = value,
            ) {
                // A third line for the few names that need it: they end in what tells them
                // apart ("… Convergence EMEA - Türkiye").
                Text(
                    EventNameFormatter.cardName(event.name),
                    style = ListRowMetrics.titleStyle,
                    color = Flank.colors.ink,
                    maxLines = if (Flank.isLargeText) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                )
                event.subtitle?.let { Text(it, style = ListRowMetrics.subtitleStyle, color = Flank.colors.inkSoft) }
            }
        }
    }
}

/** The one thing worth calling out about an event in a list: a match is on right now. */
@Composable
fun EventLiveLabel() {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        LiveDot()
        Text("Live", maxLines = 1)
    }
}
