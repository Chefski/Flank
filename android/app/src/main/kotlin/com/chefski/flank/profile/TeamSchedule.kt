package com.chefski.flank.profile

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.chefski.flank.data.facts.FlankDates
import com.chefski.flank.data.facts.MatchDay
import com.chefski.flank.data.facts.MatchFacts
import com.chefski.flank.data.facts.TeamFixtureFacts
import com.chefski.flank.data.facts.TeamFixtureSchedule
import com.chefski.flank.data.facts.countdownText
import com.chefski.flank.data.model.V2TeamFixture
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3MatchSource
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.store.TeamScheduleState
import com.chefski.flank.data.store.TeamSectionState
import com.chefski.flank.design.DateReading
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LiveDot
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalNow
import com.chefski.flank.design.LogoMark
import com.chefski.flank.design.Motion
import com.chefski.flank.design.Press
import com.chefski.flank.design.Space
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pressable
import com.chefski.flank.design.time
import com.chefski.flank.match.LocalMatchSeeds
import com.chefski.flank.match.MatchCard
import com.chefski.flank.match.MatchCardSkeleton
import com.chefski.flank.match.MatchDayHeader
import com.chefski.flank.match.rememberShownFacts
import com.chefski.flank.match.travelsAs
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** What a team plays next: the first match as a card, the rest as rows by day. */
internal fun LazyListScope.teamSchedule(
    state: TeamSectionState<List<V2TeamFixture>>,
    schedule: TeamScheduleState,
    teamName: String,
    modifier: Modifier,
    onRetry: () -> Unit,
    onHydrate: suspend (V2TeamFixture) -> Unit,
) {
    val below = modifier.padding(top = SectionTop)
    loadedSection("schedule", state, "Schedule unavailable", below, onRetry, skeleton = { MatchCardSkeleton() }) { fixtures ->
        // One item: a team has a handful of matches ahead of it at most.
        part("schedule", below.gutter(), holdsPage = true) { Schedule(fixtures, schedule, teamName, onHydrate) }
    }
}

@Composable
private fun Schedule(
    fixtures: List<V2TeamFixture>,
    schedule: TeamScheduleState,
    teamName: String,
    onHydrate: suspend (V2TeamFixture) -> Unit,
) {
    val now = LocalNow.current.value
    val zone = LocalDateReading.current.zone
    val items = remember(fixtures, schedule, now, zone) {
        TeamFixtureSchedule.hidingCompleted(TeamFixtureSchedule.upcoming(fixtures, now, zone), schedule.details)
    }
    val next = items.firstOrNull()?.fixture
    if (next == null) {
        EmptyState(Illustration.Calendar, "Nothing scheduled", message = "New matches show up here.")
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.section)) {
        if (TeamFixtureSchedule.hasCard(next, schedule.unavailable)) {
            key(next.matchId) { NextMatch(next, schedule.details[next.matchId], onHydrate) }
        }
        for (day in TeamFixtureSchedule.days(items, schedule.details, schedule.unavailable, zone)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MatchDayHeader(day.date)
                for ((index, item) in day.items) {
                    key(item.fixture.matchId) {
                        val hydrates = TeamFixtureSchedule.shouldHydrate(item, index, now, zone)
                        LaunchedEffect(hydrates) { if (hydrates) onHydrate(item.fixture) }
                        FixtureRow(item, teamName, schedule.details[item.fixture.matchId], now)
                    }
                }
            }
        }
    }
}

// MARK: The next match

@Composable
private fun NextMatch(fixture: V2TeamFixture, detail: V3MatchDetail?, onHydrate: suspend (V2TeamFixture) -> Unit) {
    LaunchedEffect(Unit) { onHydrate(fixture) }
    AnimatedContent(
        detail,
        transitionSpec = {
            fadeIn(Motion.settle(80)) togetherWith fadeOut(Motion.leave()) using SizeTransform(clip = false) { _, _ -> Motion.move() }
        },
        contentKey = { it != null },
        label = "next match",
    ) { shown ->
        if (shown == null) {
            MatchCardSkeleton()
        } else {
            MatchCard(
                rememberShownFacts(remember(shown) { MatchFacts(shown) }),
                Modifier
                    .fillMaxWidth()
                    .pressable(label = "Open the match", onClick = rememberOpenMatch(shown.id, shown))
                    .travelsAs(shown.id),
            )
        }
    }
}

/** Opens a match, whose page starts with what is known of it here. */
@Composable
private fun rememberOpenMatch(matchId: Int, detail: V3MatchDetail?): () -> Unit {
    val open = LocalOpen.current
    val seeds = LocalMatchSeeds.current
    return {
        if (detail != null) seeds.put(detail.listed)
        open(Page.Match(matchId))
    }
}

/** The match as a list would have it. */
private val V3MatchDetail.listed: V3Match
    get() = V3Match(id = id, source = V3MatchSource.Team, url = url, status = status, startsAt = startsAt, event = event, teams = teams)

// MARK: The rest

/** An upcoming match from the side of the team whose page this is. The day is in the heading above. */
@Composable
private fun FixtureRow(item: TeamFixtureSchedule.Item, teamName: String, detail: V3MatchDetail?, now: Instant) {
    val reading = LocalDateReading.current
    val facts = remember(item, teamName, detail) { TeamFixtureFacts.of(item.fixture, teamName, detail) }
    val matchId = item.fixture.numericId
    val link = if (matchId == null) {
        Modifier
    } else {
        Modifier.pressable(Press.Row, label = "Open the match", onClick = rememberOpenMatch(matchId, detail))
    }
    val spoken = listOfNotNull(
        "Versus ${facts.opponentName}",
        facts.eventLine.nilIfBlank(),
        spokenTiming(detail, item.day, now, reading),
    ).joinToString(", ")
    ListRow(
        facts.opponentName,
        link.clearAndSetSemantics { contentDescription = spoken },
        subtitle = facts.eventLine,
        leading = { LogoMark(facts.opponentImage.preferred(Flank.colors.isDark), facts.opponentName, ListRowMetrics.visual) },
        trailing = { Timing(detail, now) },
    )
}

/** When it starts, counting down through the last hour. */
@Composable
private fun Timing(detail: V3MatchDetail?, now: Instant) {
    val startsAt = detail?.startsAt
    if (detail?.status == V3MatchStatus.Live) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            LiveDot()
            Text("Live")
        }
    } else if (startsAt != null) {
        val isSoon = Duration.between(now, startsAt) < Duration.ofHours(1)
        Text(
            if (isSoon) countdownText(startsAt, now) else LocalDateReading.current.time(startsAt),
            color = if (isSoon) Flank.colors.brandText else Flank.colors.ink,
        )
    }
}

private fun spokenTiming(detail: V3MatchDetail?, day: LocalDate?, now: Instant, reading: DateReading): String? {
    val startsAt = detail?.startsAt
    return when {
        detail?.status == V3MatchStatus.Live -> "Live now"
        startsAt != null -> {
            val start = FlankDates.fullDayAndTime(startsAt, reading.zone, reading.locale, reading.is24Hour)
            "${countdownText(startsAt, now)}, $start"
        }
        day != null -> MatchDay.title(day, now, reading.zone, reading.locale)
        else -> null
    }
}
