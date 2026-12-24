package com.chefski.flank.rankings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chefski.flank.data.model.Rankings
import com.chefski.flank.design.Flank
import com.chefski.flank.design.LocalPane
import com.chefski.flank.design.LocalReduceMotion
import com.chefski.flank.design.LogoMark
import com.chefski.flank.design.MatchCardColor
import com.chefski.flank.design.Motion
import com.chefski.flank.design.Radius
import com.chefski.flank.design.SkeletonGroup
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.fixed
import com.chefski.flank.design.pressable
import com.chefski.flank.design.rememberLogoAnalysis
import com.chefski.flank.design.tabular
import com.chefski.flank.nav.LocalOpen
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/** Second, first, third: the order they stand in. */
private val Places = listOf(1, 0, 2)
private val StepHeights = listOf(104.dp, 72.dp, 48.dp)
private val MarkSizes = listOf(92.dp, 72.dp, 64.dp)
/** What shows of a step that is waiting. */
private val LowStep = 24.dp
/** Panes narrower than this get smaller logos, or the winner's wouldn't fit its column. */
private val FullSizeWidth = 375.dp

/** Who is on the podium and how far up each of them is. */
@Stable
private class PodiumStand(standing: List<Rankings>) {
    var teams by mutableStateOf(standing)
        private set
    /** From 0 for a low, empty step to 1. Best team first. */
    val heights = List(Places.size) { Animatable(if (it < standing.size) 1f else 0f) }

    suspend fun show(next: List<Rankings>, reduceMotion: Boolean, onRise: () -> Unit) = coroutineScope {
        // The same three with fresher records just stay where they are.
        if (next.map(Rankings::rowId) != teams.map(Rankings::rowId)) {
            // Down first, so nobody's logo changes while they are standing there.
            heights.map { launch { it.animateTo(0f, if (reduceMotion) Motion.reduced() else Motion.press()) } }.joinAll()
        }
        teams = next
        if (next.isNotEmpty()) onRise()
        for (place in next.indices) {
            launch {
                // Third, second, then the winner.
                if (heights[place].value == 0f && !reduceMotion) delay((next.lastIndex - place) * 90L)
                heights[place].animateTo(1f, if (reduceMotion) Motion.reduced() else Motion.pop())
            }
        }
    }
}

/**
 * The best three teams of a region standing on steps, number one in its own colour. The steps
 * wait low while a region loads, spring up under their teams when it arrives, and duck before
 * the next three come up.
 *
 * @param teams Best first. Null while they load.
 * @param seen The podium that has already sprung up, which then stands from the start.
 */
@Composable
internal fun RankingsPodium(
    teams: List<Rankings>?,
    seen: List<String>,
    onSeen: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val stand = remember { PodiumStand(teams.orEmpty().takeIf { it.map(Rankings::rowId) == seen }.orEmpty()) }
    LaunchedEffect(teams) {
        val next = teams.orEmpty()
        stand.show(next, reduceMotion) { onSeen(next.map(Rankings::rowId)) }
    }
    Row(
        modifier.fillMaxWidth().semantics { isTraversalGroup = true },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (place in Places) Standing(stand, place, isLoading = teams == null, Modifier.weight(1f))
    }
}

/** One team with the step under it. Without a team it keeps the room, so rows below don't jump. */
@Composable
private fun Standing(stand: PodiumStand, place: Int, isLoading: Boolean, modifier: Modifier) {
    val team = stand.teams.getOrNull(place)
    val open = LocalOpen.current
    val isDark = Flank.colors.isDark
    val reduceMotion = LocalReduceMotion.current
    val height = stand.heights[place]
    val travel = if (reduceMotion) 0.dp else StepHeights[place] - LowStep
    val link = if (team == null) {
        Modifier.clearAndSetSemantics {}
    } else {
        Modifier.pressable(label = "Open the team") { open(team.page(isDark)) }.clearAndSetSemantics {
            contentDescription = team.accessibilitySummary
            traversalIndex = place.toFloat()
        }
    }
    val drop = { travel * (1 - height.value) }
    Column(modifier.then(link), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Box(Modifier.graphicsLayer { translationY = drop().toPx() }, contentAlignment = Alignment.BottomCenter) {
            StandingTeam(
                team, place,
                Modifier.graphicsLayer {
                    val scale = if (reduceMotion) 1f else 0.4f + 0.6f * height.value
                    scaleX = scale
                    scaleY = scale
                    alpha = height.value.coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0.5f, 1f)
                },
            )
            WaitingTeam(place, isShown = team == null && isLoading)
        }
        Step(team, place, { height.value.coerceIn(0f, 1f) }, drop)
    }
}

@Composable
private fun rememberMarkSize(place: Int) = MarkSizes[place] * (LocalPane.current.width / FullSizeWidth).coerceAtMost(1f)

@Composable
private fun StandingTeam(team: Rankings?, place: Int, modifier: Modifier) {
    Column(modifier, Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
        LogoMark(
            team?.image?.preferred(Flank.colors.isDark), team?.team, rememberMarkSize(place), Modifier.padding(bottom = 6.dp),
        )
        val style = if (place == 0) Type.headline else Type.subheadline.bold
        Text(
            team?.team.orEmpty(),
            style = style,
            color = Flank.colors.ink,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = style.fontSize, stepSize = 1.sp),
        )
        Text(team?.record.orEmpty(), style = Type.subheadline.tabular, color = Flank.colors.inkSoft, maxLines = 1)
    }
}

/** Someone yet to be known, waiting on a low step. */
@Composable
private fun WaitingTeam(place: Int, isShown: Boolean) {
    AnimatedVisibility(isShown, enter = fadeIn(Motion.reduced()), exit = fadeOut(Motion.leave())) {
        SkeletonGroup(Modifier.padding(bottom = 12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(rememberMarkSize(place)).background(Flank.colors.surfaceStrong, CircleShape))
                Box(Modifier.size(64.dp, 14.dp).background(Flank.colors.surfaceStrong, CircleShape))
            }
        }
    }
}

/**
 * The step with the place on it. The winner's takes the colour of their logo.
 *
 * @param strength How much of the place and the colour shows, 0 to 1.
 * @param drop How far the top of the step is below where it will stand.
 */
@Composable
private fun Step(team: Rankings?, place: Int, strength: () -> Float, drop: () -> Dp) {
    val colors = Flank.colors
    val analysis = rememberLogoAnalysis(if (place == 0) team?.image?.preferred(isDark = true) else null)
    val color = analysis?.let { MatchCardColor.fill(it.colors) ?: MatchCardColor.neutral(colors.isDark) }
    val fill by animateColorAsState(color ?: colors.surface, Motion.settle(), label = "step")
    val digit by animateColorAsState(if (color != null) Color.White else colors.inkSoft, Motion.settle(), label = "digit")
    val isFirst = place == 0
    Box(
        Modifier.fillMaxWidth().height(StepHeights[place]).drawBehind {
            val top = Offset(0f, drop().toPx())
            val step = Size(size.width, size.height - top.y)
            val radius = CornerRadius(Radius.medium.toPx().coerceAtMost(step.height / 2))
            drawRoundRect(colors.surface, top, step, radius)
            drawRoundRect(fill, top, step, radius, alpha = strength())
        },
        contentAlignment = Alignment.TopCenter,
    ) {
        Text(
            team?.rank.orEmpty(),
            Modifier.padding(top = if (isFirst) 14.dp else 10.dp).graphicsLayer {
                translationY = drop().toPx()
                alpha = strength()
            },
            style = Type.largeTitle.bold.fixed(if (isFirst) 40.dp else 26.dp),
            color = digit,
        )
    }
}
