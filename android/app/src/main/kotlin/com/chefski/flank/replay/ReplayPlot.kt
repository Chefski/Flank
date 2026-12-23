package com.chefski.flank.replay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.chefski.flank.R
import com.chefski.flank.data.facts.ReplayFrame
import com.chefski.flank.data.facts.ReplayPlace
import com.chefski.flank.data.facts.isVictimAbove
import com.chefski.flank.data.facts.place
import com.chefski.flank.data.facts.spikePlace
import com.chefski.flank.data.model.ReplayEvent
import com.chefski.flank.data.model.ReplayEventKind
import com.chefski.flank.data.model.ReplayRound
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankIcon
import com.chefski.flank.design.LocalControlFill
import com.chefski.flank.design.LocalReduceMotion
import com.chefski.flank.design.Motion
import com.chefski.flank.design.Radius
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.fixed
import com.chefski.flank.design.medium
import com.chefski.flank.match.AgentIcon
import com.chefski.flank.match.MatchTint
import kotlin.math.roundToInt

/**
 * Positions of one moment of the round on a quiet square: living players as their agents ringed
 * in the team's colour, deaths as crosses, the current kill as a line from killer to victim, and
 * the spike once planted. Between moments everybody walks to where they are next.
 */
@Composable
fun ReplayPlot(round: ReplayRound, eventIndex: Int, frame: ReplayFrame, modifier: Modifier = Modifier) {
    val dots = Flank.colors.inkFaint
    // The map is the same way round in every language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(
            modifier
                .aspectRatio(1f)
                .clip(RoundedCornerShape(Radius.large))
                .background(Flank.colors.surface)
                // A sense of distance, no more: the replay has no picture of the map to draw on.
                .drawBehind {
                    val step = size.width / 9
                    for (row in 1..8) for (column in 1..8) {
                        drawCircle(dots, 1.25.dp.toPx(), Offset(step * column, step * row), alpha = 0.7f)
                    }
                },
        ) {
            val density = LocalDensity.current
            val place = remember(frame, constraints.maxWidth, density) {
                // Keeps markers and names at the edge of the map inside the square.
                val inset = with(density) { 30.dp.toPx() }
                val scale = (constraints.maxWidth - inset * 2) / frame.side.toFloat();
                { at: ReplayPlace? ->
                    at?.let { Offset(inset + (it.x - frame.x).toFloat() * scale, inset + (it.y - frame.y).toFloat() * scale) }
                }
            }
            // Another round is another scene: it fades in instead of sending everybody across
            // the map.
            AnimatedContent(
                round,
                transitionSpec = { fadeIn(Motion.settle(80)) togetherWith fadeOut(Motion.leave()) },
                contentKey = { it.number },
                label = "round",
            ) { shown -> Moment(shown, eventIndex.coerceIn(0, (shown.events.size - 1).coerceAtLeast(0)), place) }
        }
    }
}

private typealias Place = (ReplayPlace?) -> Offset?

@Composable
private fun Moment(round: ReplayRound, index: Int, place: Place) {
    val event = round.events.getOrNull(index)
    val agents = remember(round) { round.agentsByPlayer }
    val density = LocalDensity.current.density
    val isVictimAbove = event?.isVictimAbove == true
    val named = remember(round, index, place) { event?.let { namedBystanders(it, place, density) }.orEmpty() }

    Box(Modifier.fillMaxSize()) {
        // Keyed by its place in the round, so that a cross stays the same one from then on.
        round.events.forEachIndexed { at, death ->
            val point = if (death.kind == ReplayEventKind.Kill) place(death.position?.place) else null
            if (point != null) {
                key("death", at) {
                    Mark(at <= index, point, Modifier.zIndex(if (at == index) 3f else 0f)) {
                        DeathMark(
                            MatchTint.of(death.victimSlot.position),
                            name = death.victim?.takeIf { at == index && it.isNotBlank() },
                            isCurrent = at == index,
                            isNameAbove = isVictimAbove,
                        )
                    }
                }
            }
        }

        if (event?.kind == ReplayEventKind.Kill) {
            val from = place(event.origin?.place)
            val to = place(event.position?.place)
            if (from != null && to != null) key("shot", index) { ShotLine(from, to, MatchTint.of(event.slot.position)) }
        }

        val spikePlace = remember(round, index, place) { place(round.spikePlace(index)) }
        // Kept, so that it can shrink away from where it lay.
        val lastSpike = remember { arrayOfNulls<Offset>(1) }
        if (spikePlace != null) lastSpike[0] = spikePlace
        lastSpike[0]?.let { Mark(spikePlace != null, it, Modifier.zIndex(1f)) { SpikeMark() } }

        // Everybody who is seen in the round, so that who dies can leave the map.
        val everyone = remember(round) { round.events.flatMap { it.positions }.map { it.player }.distinct() }
        for (name in everyone) {
            key("player", name) {
                val player = event?.positions?.firstOrNull { it.player == name }
                val point = place(player?.place)
                Walker(point, isActor = name == event?.player) {
                    val isActor = name == event?.player
                    PlayerMark(
                        name = if (isActor || name in named) name else null,
                        agent = agents[name],
                        color = MatchTint.of(remember(round) { round.events.firstNotNullOfOrNull { e -> e.positions.firstOrNull { it.player == name } } }?.slot?.position),
                        isActor = isActor,
                        isNameAbove = isActor && event.kind == ReplayEventKind.Kill && !isVictimAbove,
                    )
                }
            }
        }
    }
}

/** A player on their way to [target], or off the map when it is null. */
@Composable
private fun Walker(target: Offset?, isActor: Boolean, content: @Composable () -> Unit) {
    val reduceMotion = LocalReduceMotion.current
    val position = remember { Animatable(target ?: Offset.Zero, Offset.VectorConverter) }
    val wasShown = remember { booleanArrayOf(target != null) }
    LaunchedEffect(target) {
        if (target == null) {
            wasShown[0] = false
        } else if (wasShown[0] && !reduceMotion) {
            position.animateTo(target, Motion.move())
        } else {
            // Not from where they were before they were gone.
            wasShown[0] = true
            position.snapTo(target)
        }
    }
    AnimatedVisibility(
        target != null,
        Modifier.zIndex(if (isActor) 2f else 1f).centredAt { position.value },
        enter = fadeIn(Motion.reduced()) + scaleIn(Motion.move(), 0.4f),
        exit = fadeOut(Motion.leave()) + scaleOut(Motion.press(), 0.4f),
    ) { content() }
}

@Composable
private fun Mark(isShown: Boolean, at: Offset, modifier: Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(
        isShown,
        modifier.centredAt { at },
        enter = fadeIn(Motion.reduced()) + scaleIn(Motion.move(), 0.4f),
        exit = fadeOut(Motion.leave()) + scaleOut(Motion.press(), 0.4f),
    ) { content() }
}

/** Puts the middle of something at a point of the plot. Reads the point while placing only. */
private fun Modifier.centredAt(point: () -> Offset) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(0, 0) {
        val at = point()
        placeable.place((at.x - placeable.width / 2f).roundToInt(), (at.y - placeable.height / 2f).roundToInt())
    }
}

/**
 * The players whose name fits next to their marker. The two in the current event always have
 * theirs, so others give way to them, and to every marker.
 */
private fun namedBystanders(event: ReplayEvent, place: Place, density: Float): Set<String> {
    fun box(x: Float, y: Float, width: Float, height: Float) = Rect(Offset(x, y), Size(width * density, height * density))
    fun label(name: String, centre: Offset, below: Int): Rect {
        val width = name.length * 6f + 4
        return box(centre.x - width * density / 2, centre.y + below * density, width, 12f)
    }
    val players = event.positions.mapNotNull { player -> place(player.place)?.let { player.player to it } }
    val taken = players.map { (_, at) -> box(at.x - 13 * density, at.y - 13 * density, 26f, 26f) }.toMutableList()
    val isKill = event.kind == ReplayEventKind.Kill
    val isVictimAbove = event.isVictimAbove
    players.firstOrNull { it.first == event.player }?.let { (name, at) -> taken += label(name, at, if (isKill && !isVictimAbove) -28 else 14) }
    val victim = event.victim
    val body = place(event.position?.place)
    if (isKill && victim != null && body != null) taken += label(victim, body, if (isVictimAbove) -20 else 8)

    val named = mutableSetOf<String>()
    for ((name, at) in players) {
        if (name == event.player) continue
        val frame = label(name, at, 14)
        if (taken.any(frame::overlaps)) continue
        taken += frame
        named += name
    }
    return named
}

// MARK: Marks

@Composable
internal fun PlayerMark(name: String?, agent: String?, color: Color, isActor: Boolean = false, isNameAbove: Boolean = false) {
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .graphicsLayer {
                    scaleX = if (isActor) 1.12f else 1f
                    scaleY = scaleX
                }
                .then(if (isActor) Modifier.border(1.5.dp, color, CircleShape).padding(3.5.dp) else Modifier)
                .background(color, CircleShape)
                .padding(2.5.dp),
        ) {
            CompositionLocalProvider(LocalControlFill provides Flank.colors.surfaceStrong) { AgentIcon(agent, size = 22.dp) }
        }
        if (name != null) MarkName(name, isStrong = isActor, isAbove = isNameAbove, distance = 21)
    }
}

@Composable
internal fun DeathMark(color: Color, name: String?, isCurrent: Boolean = true, isNameAbove: Boolean = false) {
    Box(contentAlignment = Alignment.Center) {
        FlankIcon(
            R.drawable.ic_close,
            Modifier.graphicsLayer {
                scaleX = if (isCurrent) 1.15f else 0.8f
                scaleY = scaleX
                alpha = if (isCurrent) 1f else 0.5f
            },
            size = 22.dp,
            color = color,
        )
        if (name != null) MarkName(name, isStrong = true, isAbove = isNameAbove, distance = 17)
    }
}

@Composable
internal fun SpikeMark() {
    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
        Spacer(Modifier.size(14.dp).rotate(45f).background(Flank.colors.live, RoundedCornerShape(4.dp)))
    }
}

/** Of a fixed size: the plot doesn't grow with the text, and the sentence under it does. */
@Composable
private fun MarkName(name: String, isStrong: Boolean, isAbove: Boolean, distance: Int) {
    Text(
        name,
        // Doesn't count towards the size of the mark, which is centred on its player.
        Modifier.layout { measurable, _ ->
            val text = measurable.measure(Constraints())
            layout(0, 0) {
                val centre = distance.dp.roundToPx() * if (isAbove) -1 else 1
                text.place(-text.width / 2, centre - text.height / 2)
            }
        }.wrapContentSize(unbounded = true),
        style = (if (isStrong) Type.caption2.bold else Type.caption2.medium).fixed(10.dp),
        color = if (isStrong) Flank.colors.ink else Flank.colors.inkSoft,
        maxLines = 1,
        softWrap = false,
    )
}

/** Draws itself from the killer to the victim. */
@Composable
private fun ShotLine(from: Offset, to: Offset, color: Color) {
    val reduceMotion = LocalReduceMotion.current
    val drawn = remember { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) { drawn.animateTo(1f, Motion.settle()) }
    Spacer(
        Modifier.fillMaxSize().drawBehind {
            drawLine(
                color, from, from + (to - from) * drawn.value, 2.dp.toPx(), StrokeCap.Round,
                PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 6.dp.toPx())),
            )
        },
    )
}
