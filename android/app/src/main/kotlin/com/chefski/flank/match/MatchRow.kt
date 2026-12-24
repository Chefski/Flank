package com.chefski.flank.match

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chefski.flank.LocalGraph
import com.chefski.flank.R
import com.chefski.flank.data.facts.MatchDay
import com.chefski.flank.data.facts.MatchFacts
import com.chefski.flank.data.facts.isUndecidedTeam
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankIcon
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LiveDot
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalNow
import com.chefski.flank.design.OpenMark
import com.chefski.flank.design.Press
import com.chefski.flank.design.ScorePair
import com.chefski.flank.design.SkeletonCard
import com.chefski.flank.design.SkeletonGroup
import com.chefski.flank.design.SkeletonLine
import com.chefski.flank.design.Space
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.pressable
import com.chefski.flank.design.semibold
import com.chefski.flank.design.tabular
import com.chefski.flank.design.time
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.LocalPageBeside
import com.chefski.flank.nav.Page
import java.time.Instant
import java.time.LocalDate

/**
 * The matches opened from lists lately, by id, so that a match page can start with what the
 * list already knew instead of a placeholder.
 */
class MatchSeeds {
    private val matches = androidx.collection.LruCache<Int, V3Match>(50)
    fun put(match: V3Match) { matches.put(match.id, match) }
    operator fun get(matchId: Int): V3Match? = matches[matchId]
}

val LocalMatchSeeds = staticCompositionLocalOf { MatchSeeds() }

/** What may be shown of a match: without its result while spoiler-free mode hides it. */
@Composable
fun rememberShownFacts(match: V3Match): MatchFacts = rememberShownFacts(remember(match) { MatchFacts(match) })

@Composable
fun rememberShownFacts(facts: MatchFacts): MatchFacts {
    val spoilers = LocalGraph.current.spoilers
    val state by spoilers.state.collectAsStateWithLifecycle()
    return remember(facts, state) { state.facts(facts) }
}

/**
 * The everyday match in a list: who plays, in which event, and the one thing that matters
 * about it now (when it starts, or the score). Opens the match page.
 */
@Composable
fun MatchRow(match: V3Match, modifier: Modifier = Modifier, note: String? = null, showsResult: Boolean = false) {
    val open = LocalOpen.current
    val seeds = LocalMatchSeeds.current
    val page = Page.Match(match.id)
    val facts = remember(match) { MatchFacts(match) }
    Box(modifier) {
        OpenMark(LocalPageBeside.current?.id == page.id) {
            MatchRowLabel(
                if (showsResult) facts else rememberShownFacts(facts),
                Modifier.pressable(Press.Row, label = "Open the match") {
                    seeds.put(match)
                    open(page)
                },
                note,
            )
        }
    }
}

/**
 * What a [MatchRow] shows, for lists that open the match their own way.
 *
 * @param facts What may be shown; see [rememberShownFacts].
 * @param note Replaces the grey line, which otherwise names the event.
 */
@Composable
fun MatchRowLabel(facts: MatchFacts, modifier: Modifier = Modifier, note: String? = null) {
    val reading = LocalDateReading.current
    // Only a match that is about to start changes with the clock.
    val now = if (facts.status == V3MatchStatus.Scheduled && facts.hasStartTime) LocalNow.current.value else remember { Instant.now() }
    val summary = remember(facts, now, reading) { facts.accessibilityLabel(now, reading.zone, reading.locale, reading.is24Hour) }
    val isLarge = Flank.isLargeText
    Row(
        modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = summary }
            .padding(vertical = Space.row),
        horizontalArrangement = Arrangement.spacedBy(ListRowMetrics.gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TeamPair(facts.first, facts.second, facts.matchId, size = rememberPairSize())
        // One team per line: two short lines read faster than one long "A vs B", and a long
        // name can't push the other team off the row.
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            TeamName(facts, 0, isLarge)
            TeamName(facts, 1, isLarge)
            Text(
                note ?: facts.eventLine(LocalHidesEventName.current),
                Modifier.padding(top = 3.dp),
                style = ListRowMetrics.subtitleStyle,
                color = Flank.colors.inkSoft,
                maxLines = if (isLarge) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (isLarge) RowEnd(facts, now)
        }
        if (!isLarge) RowEnd(facts, now)
    }
}

@Composable
private fun rememberPairSize() = (56 * LocalDensity.current.fontScale).coerceIn(56f, 72f).dp

@Composable
private fun TeamName(facts: MatchFacts, position: Int, isLarge: Boolean) {
    val name = facts.team(position)?.name?.trim()?.ifEmpty { null }
    val isQuiet = facts.loser == position || isUndecidedTeam(name)
    Text(
        name ?: "TBD",
        style = ListRowMetrics.titleStyle,
        color = if (isQuiet) Flank.colors.inkSoft else Flank.colors.ink,
        maxLines = if (isLarge) 2 else 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RowEnd(facts: MatchFacts, now: Instant) {
    val isLive = facts.status == V3MatchStatus.Live
    val startsAt = facts.startsAt
    when {
        facts.isResultHidden || isLive || facts.hasScore ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (isLive) LiveDot()
                if (facts.isResultHidden) {
                    FlankIcon(R.drawable.ic_hidden, size = 20.dp, color = Flank.colors.inkSoft)
                } else {
                    ScorePair(facts.first?.score, facts.second?.score, Type.title3.bold, loser = facts.loser)
                }
            }
        startsAt != null && facts.status != V3MatchStatus.Completed -> {
            val reading = LocalDateReading.current
            val minutes = facts.minutesToStart(now)
            Text(
                when {
                    minutes != null -> "in $minutes min"
                    facts.hasStartTime -> reading.time(startsAt)
                    else -> "TBD"
                },
                style = Type.body.semibold.tabular,
                color = when {
                    minutes != null -> Flank.colors.brandText
                    facts.hasStartTime -> Flank.colors.ink
                    else -> Flank.colors.inkSoft
                },
                maxLines = 1,
            )
        }
    }
}

/** The heading above a day of matches. */
@Composable
fun MatchDayHeader(date: LocalDate?, modifier: Modifier = Modifier) {
    val reading = LocalDateReading.current
    // Turns "Tomorrow" into "Today" if the app stays open past midnight.
    Text(
        MatchDay.title(date, LocalNow.current.value, reading.zone, reading.locale),
        modifier.semantics { heading() },
        style = Type.title3.bold,
        color = Flank.colors.ink,
    )
}

// MARK: Placeholders, with the exact geometry of the real ones

/** A day heading and match rows, fading out towards the bottom. */
@Composable
fun MatchListSkeleton(modifier: Modifier = Modifier, count: Int = 6) {
    SkeletonGroup(modifier) {
        Column {
            SkeletonLine(84.dp, Modifier.padding(top = 8.dp, bottom = 4.dp), Type.title3)
            repeat(count) { index ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = Space.row).graphicsLayer { alpha = 1 - 0.75f * index / count },
                    horizontalArrangement = Arrangement.spacedBy(ListRowMetrics.gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val size = rememberPairSize()
                    val circle = @Composable {
                        Box(Modifier.size(size * 0.66f).background(Flank.colors.surfaceStrong, CircleShape))
                    }
                    Overlap(size, size * 0.66f, first = circle, second = circle)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        SkeletonLine(FirstWidths[index % 4], style = ListRowMetrics.titleStyle)
                        SkeletonLine(SecondWidths[index % 4], style = ListRowMetrics.titleStyle)
                        SkeletonLine(EventWidths[index % 4], Modifier.padding(top = 3.dp), ListRowMetrics.subtitleStyle)
                    }
                    SkeletonLine(44.dp, Modifier.width(44.dp))
                }
            }
        }
    }
}

private val FirstWidths = listOf(118.dp, 92.dp, 134.dp, 104.dp)
private val SecondWidths = listOf(86.dp, 122.dp, 98.dp, 78.dp)
private val EventWidths = listOf(142.dp, 108.dp, 126.dp, 156.dp)

/** A [MatchCard] that hasn't loaded. */
@Composable
fun MatchCardSkeleton(modifier: Modifier = Modifier) = SkeletonCard(214.dp, modifier)
