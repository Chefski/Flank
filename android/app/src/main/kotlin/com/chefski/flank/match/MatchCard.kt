package com.chefski.flank.match

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import coil3.compose.AsyncImage
import com.chefski.flank.R
import com.chefski.flank.data.api.imageUrl
import com.chefski.flank.data.facts.MatchFacts
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankIcon
import com.chefski.flank.design.LiveDot
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalNow
import com.chefski.flank.design.LocalWindowLayout
import com.chefski.flank.design.LogoLibrary
import com.chefski.flank.design.MatchCardColor
import com.chefski.flank.design.Motion
import com.chefski.flank.design.Radius
import com.chefski.flank.design.ScoreDigits
import com.chefski.flank.design.ScorePair
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.medium
import com.chefski.flank.design.pressable
import com.chefski.flank.design.rememberLogoAnalysis
import com.chefski.flank.design.semibold
import com.chefski.flank.design.tabular
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.LocalSharedTransition
import com.chefski.flank.nav.Page

/** Set by an event's own page: matches there show stage · series instead of repeating its name. */
val LocalHidesEventName = compositionLocalOf { false }

/** White at the lowest strength that keeps large digits at 3:1 on any card colour. */
private val Soft = Color.White.copy(alpha = 0.72f)

/**
 * The one bold thing on a screen: a match on a flat card in a team's colour. Leads the Matches
 * tab, and as the [isHero] it heads the match page, so the same card can travel between them.
 *
 * @param facts What may be shown. The caller has already taken out a hidden result, as the
 *   card's colour follows whoever is ahead.
 * @param linksTeams Makes each known team a link to its page. Not on a card that is itself one.
 */
@Composable
fun MatchCard(facts: MatchFacts, modifier: Modifier = Modifier, isHero: Boolean = false, linksTeams: Boolean = false) {
    val hidesEventName = LocalHidesEventName.current
    val reading = LocalDateReading.current
    val now = LocalNow.current.value
    val summary = remember(facts, reading, now) { facts.accessibilityLabel(now, reading.zone, reading.locale, reading.is24Hour) }
    val isStacked = Flank.isLargeText

    Box(
        modifier
            .clip(RoundedCornerShape(Radius.large))
            .then(
                // Read in one go. With links on it, the teams stay separate.
                if (linksTeams) Modifier.semantics { contentDescription = summary }
                else Modifier.clearAndSetSemantics { contentDescription = summary },
            ),
        propagateMinConstraints = true,
    ) {
        CardSurface(facts, Modifier.matchParentSize())
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = if (isHero) 26.dp else 22.dp),
            verticalArrangement = Arrangement.spacedBy(if (isHero) 24.dp else 18.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Header(facts, isHero, hidesEventName, isStacked)
            if (isStacked) StackedTeams(facts, linksTeams) else Teams(facts, isHero, linksTeams)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (facts.status == V3MatchStatus.Live) LiveDot(color = Color.White)
                Text(
                    facts.statusLine(now, reading.zone, reading.locale, reading.is24Hour),
                    style = Type.subheadline.semibold.tabular,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                if (facts.isResultHidden) FlankIcon(R.drawable.ic_hidden, size = 16.dp, color = Soft)
            }
        }
    }
}

@Composable
private fun Header(facts: MatchFacts, isHero: Boolean, hidesEventName: Boolean, isStacked: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            facts.eventLine(hidesEventName),
            style = Type.footnote.semibold,
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = if (isHero || isStacked) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        // Where in the event this match sits and how long it can go: worth a line once the
        // match has its own page.
        val detail = if (isHero) facts.detailLine(hidesEventName) else null
        if (detail != null) {
            Text(
                detail,
                style = Type.footnote.medium,
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Teams(facts: MatchFacts, isHero: Boolean, linksTeams: Boolean) {
    val mark = if (isHero) 72.dp else 60.dp
    // Marks and score share a centre line; a name of two lines only grows downwards.
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.Top) {
        TeamColumn(facts, 0, isHero, linksTeams, Modifier.weight(1f))
        Box(Modifier.heightIn(min = mark), contentAlignment = Alignment.Center) {
            Centre(facts, isHero)
        }
        TeamColumn(facts, 1, isHero, linksTeams, Modifier.weight(1f))
    }
}

@Composable
private fun TeamColumn(facts: MatchFacts, position: Int, isHero: Boolean, linksTeams: Boolean, modifier: Modifier) {
    val team = facts.team(position)
    Column(
        modifier.opensTeam(team, linksTeams),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TeamMark(MatchSide(team, facts.matchId, position), if (isHero) 72.dp else 60.dp, isOnColor = true)
        val style = if (isHero) Type.callout.semibold else Type.subheadline.semibold
        Text(
            team.shownName,
            style = style,
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            // A name that only just misses the line gets smaller rather than breaking.
            autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = style.fontSize, stepSize = 1.sp),
        )
    }
}

@Composable
private fun Centre(facts: MatchFacts, isHero: Boolean) {
    AnimatedContent(
        facts.hasScore,
        transitionSpec = {
            fadeIn(Motion.settle(100)) togetherWith fadeOut(Motion.leave()) using SizeTransform(clip = false) { _, _ -> Motion.move() }
        },
        contentAlignment = Alignment.Center,
        label = "score",
    ) { hasScore ->
        if (hasScore) {
            val scale = LocalDensity.current.fontScale
            val size = (if (isHero) 64f else 52f).coerceAtMost(84f / scale)
            ScorePair(
                facts.first?.score, facts.second?.score, Type.display(size).bold,
                loser = facts.loser, color = Color.White, softColor = Soft, spacing = 6.dp,
            )
        } else {
            Text("vs", style = Type.title2.semibold, color = Color.White)
        }
    }
}

/** Large text: a line per team, with its score at the end. */
@Composable
private fun StackedTeams(facts: MatchFacts, linksTeams: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        for (position in 0..1) {
            val team = facts.team(position)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).opensTeam(team, linksTeams),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TeamMark(MatchSide(team, facts.matchId, position), 48.dp, isOnColor = true)
                    Text(team.shownName, style = Type.headline, color = Color.White)
                }
                if (facts.hasScore) {
                    ScoreDigits(team?.score, Type.title.bold, color = if (facts.loser == position) Soft else Color.White)
                }
            }
        }
    }
}

private val V3TeamRef?.shownName: String get() = this?.name?.trim()?.ifEmpty { null } ?: "TBD"

@Composable
private fun Modifier.opensTeam(team: V3TeamRef?, isLink: Boolean): Modifier {
    val id = team?.id
    if (!isLink || id == null) return this
    val open = LocalOpen.current
    return this
        .pressable(label = "Open the team") { open(Page.Team(id, team.name, team.image.preferred(isDark = true))) }
        .semantics { contentDescription = team.name }
}

// MARK: Colour

@Composable
private fun CardSurface(facts: MatchFacts, modifier: Modifier) {
    val side = MatchSide(facts.team(facts.leader), facts.matchId, facts.leader)
    val logo = rememberSideLogo(side, isDark = true)
    val color = MatchCardColor.fill(rememberLogoAnalysis(logo)?.colors)
    val neutral = MatchCardColor.neutral(Flank.colors.isDark)
    val fill by animateColorAsState(color ?: neutral, Motion.settle(), label = "card")
    Box(modifier.background(fill)) {
        val url = imageUrl(logo) ?: return@Box
        val context = LocalContext.current
        // The team's own logo, far too big, as a watermark. Darker than the card, never
        // lighter, so it can't cost the text any contrast.
        AsyncImage(
            model = remember(url) { LogoLibrary.logoRequest(context, url).build() },
            contentDescription = null,
            modifier = Modifier
                .align(Alignment.Center)
                .offset(x = if (facts.leader == 0) (-120).dp else 120.dp, y = 40.dp)
                .requiredSize(320.dp)
                .rotate(-12f),
            contentScale = ContentScale.Fit,
            colorFilter = ColorFilter.tint(if (color == null) Color.White.copy(alpha = 0.04f) else Color.Black.copy(alpha = 0.065f)),
        )
    }
}

// MARK: Opening the match

/** A match card that grows into the match page when tapped, and shrinks back into place. */
@Composable
fun MatchCardLink(match: V3Match, modifier: Modifier = Modifier) {
    val open = LocalOpen.current
    val facts = rememberShownFacts(match)
    val seeds = LocalMatchSeeds.current
    MatchCard(
        facts,
        modifier
            .pressable(label = "Open the match") {
                seeds.put(match)
                open(Page.Match(match.id))
            }
            .travelsAs(match.id),
    )
}

/** Marks the card that moves between a list and the match page. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.travelsAs(matchId: Int): Modifier {
    val shared = LocalSharedTransition.current ?: return this
    // Next to each other, both are on screen at once and there is nowhere to go.
    if (LocalWindowLayout.current.isSplit) return this
    val scope = LocalNavAnimatedContentScope.current
    return with(shared) {
        sharedBounds(
            rememberSharedContentState("match-card-$matchId"),
            scope,
            enter = fadeIn(Motion.settle()),
            exit = fadeOut(Motion.settle()),
            boundsTransform = { _, _ -> Motion.move() },
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
            clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(Radius.large)),
        )
    }
}
