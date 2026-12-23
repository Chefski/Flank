package com.chefski.flank.data.facts

import com.chefski.flank.data.model.MatchReplay
import com.chefski.flank.data.model.ReplayEvent
import com.chefski.flank.data.model.ReplayEventKind
import com.chefski.flank.data.model.ReplayPoint
import com.chefski.flank.data.model.ReplayPosition
import com.chefski.flank.data.model.ReplayRound
import com.chefski.flank.data.model.ReplayTeamSlot
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.data.nilIfBlank
import kotlin.math.max

/**
 * Names, tags and logos for the two teams, preferring the replay's own names and falling back
 * to the match's team list.
 */
data class ReplayTeamInfo(val replay: MatchReplay, val teams: List<V3TeamRef>) {
    fun team(slot: ReplayTeamSlot): V3TeamRef? = slot.position?.let(teams::getOrNull)

    fun name(slot: ReplayTeamSlot): String = replay.teams[slot]?.name.nilIfBlank()
        ?: team(slot)?.name.nilIfBlank()
        ?: when (slot) {
            ReplayTeamSlot.Team1 -> "Team 1"
            ReplayTeamSlot.Team2 -> "Team 2"
            ReplayTeamSlot.Unknown -> "Unknown team"
        }

    fun tag(slot: ReplayTeamSlot): String =
        replay.teams[slot]?.tag.nilIfBlank() ?: team(slot)?.tag.nilIfBlank() ?: name(slot)

    fun side(slot: ReplayTeamSlot, round: ReplayRound): String? = when {
        slot == ReplayTeamSlot.Unknown || round.attackingSide == ReplayTeamSlot.Unknown -> null
        round.attackingSide == slot -> "Attack"
        else -> "Defence"
    }

    /** "SGN won round 13 · Elimination". */
    fun outcome(round: ReplayRound): String {
        val winner = if (round.winner == ReplayTeamSlot.Unknown) {
            "Round ${round.number}"
        } else {
            "${tag(round.winner)} won round ${round.number}"
        }
        return listOfNotNull(winner, RoundWinMethod.of(round.endReason)?.title).joinToString(" · ")
    }

    /** The round, how it ended, the score and the sides in one sentence. */
    fun accessibilityLabel(round: ReplayRound): String = buildList {
        add("Round ${round.number}")
        add(round.phase.displayName)
        add(if (round.winner == ReplayTeamSlot.Unknown) "Winner unknown" else "${name(round.winner)} won")
        RoundWinMethod.of(round.endReason)?.let { add(it.title) }
        for ((slot, score) in listOf(
            ReplayTeamSlot.Team1 to round.score.team1,
            ReplayTeamSlot.Team2 to round.score.team2,
        )) {
            add("${name(slot)} ${score ?: "score unavailable"}")
            side(slot, round)?.let(::add)
        }
    }.joinToString(", ")
}

/** A place on the replay's canvas that is known for sure. */
data class ReplayPlace(val x: Double, val y: Double)

val ReplayPoint.place: ReplayPlace? get() = if (x == null || y == null) null else ReplayPlace(x, y)
val ReplayPosition.place: ReplayPlace? get() = if (x == null || y == null) null else ReplayPlace(x, y)
val ReplayEvent.hasPlotData: Boolean get() = position?.place != null || positions.any { it.place != null }

/**
 * Whether the victim's name goes above them. Killer and victim can stand right next to each
 * other; whoever is higher gets the name above, so the two never meet.
 */
val ReplayEvent.isVictimAbove: Boolean
    get() {
        val killer = positions.firstOrNull { it.player == player }?.place ?: origin?.place ?: return false
        val victim = position?.place ?: return false
        return victim.y < killer.y
    }

/**
 * Where the spike lies at event [index]: planted at or before it, and either not yet defused or
 * being defused at this very event.
 */
fun ReplayRound.spikePlace(index: Int): ReplayPlace? {
    var place: ReplayPlace? = null
    for ((offset, event) in events.take(index + 1).withIndex()) {
        when (event.kind) {
            ReplayEventKind.Plant -> place = event.position?.place
            ReplayEventKind.Defuse -> place = if (offset == index) place ?: event.position?.place else null
            ReplayEventKind.Kill, ReplayEventKind.Unknown -> Unit
        }
    }
    return place
}

/**
 * The part of the replay's canvas a map is played on: the smallest square around every position
 * of every round. The same for all rounds, so places stay where they are.
 *
 * Players who fall off the map are recorded thousands of units below it. They would squeeze
 * everyone else into a corner, so they don't count, and aren't in the picture.
 */
data class ReplayFrame(val x: Double, val y: Double, val side: Double) {
    companion object {
        /** Null when the replay has no usable positions. */
        fun of(replay: MatchReplay): ReplayFrame? {
            if (replay.canvasSize == null) return null
            val places = replay.rounds.flatMap { it.events }.flatMap { event ->
                event.positions.mapNotNull { it.place } + listOfNotNull(event.position?.place, event.origin?.place)
            }
            // vlr.gg's canvas is 1024 wide, or 1 when it is normalised, and a map can run a
            // little past it.
            val middle = places.map { max(it.x, it.y) }.sorted().getOrElse(places.size / 2) { 0.0 }
            val limit = (if (middle <= 1) 1 else 1024) * 1.5
            val onMap = places.filter { it.x <= limit && it.y <= limit }
            if (onMap.isEmpty()) return null
            val (left, right) = onMap.minOf { it.x } to onMap.maxOf { it.x }
            val (top, bottom) = onMap.minOf { it.y } to onMap.maxOf { it.y }
            val side = maxOf(right - left, bottom - top, Math.ulp(1.0))
            return ReplayFrame(x = (left + right - side) / 2, y = (top + bottom - side) / 2, side = side)
        }
    }
}

/** Players alive on each team. */
data class ReplayAliveCount(val team1: Int, val team2: Int) {
    companion object {
        /** One count for each event of the round, after it happened. */
        fun after(round: ReplayRound): List<ReplayAliveCount> {
            fun roster(slot: ReplayTeamSlot) = round.buys(slot).size.takeIf { it > 0 } ?: 5
            val start = ReplayAliveCount(roster(ReplayTeamSlot.Team1), roster(ReplayTeamSlot.Team2))
            return round.events.runningFold(start) { alive, event ->
                when (event.victimSlot.takeIf { event.kind == ReplayEventKind.Kill }) {
                    ReplayTeamSlot.Team1 -> alive.copy(team1 = max(alive.team1 - 1, 0))
                    ReplayTeamSlot.Team2 -> alive.copy(team2 = max(alive.team2 - 1, 0))
                    else -> alive
                }
            }.drop(1)
        }
    }
}

object ReplayEventText {
    fun actor(event: ReplayEvent): String = event.player.nilIfBlank() ?: "Unknown player"

    fun victim(event: ReplayEvent): String = event.victim.nilIfBlank() ?: "Unknown player"

    /** Short visible description, e.g. "fluxx killed Garv". */
    fun summary(event: ReplayEvent): String {
        val site = event.site.nilIfBlank()
        return when (event.kind) {
            ReplayEventKind.Kill ->
                if (event.isSpikeKill) "${victim(event)} killed by the spike" else "${actor(event)} killed ${victim(event)}"
            ReplayEventKind.Plant ->
                if (site != null) "${actor(event)} planted on $site" else "${actor(event)} planted the spike"
            ReplayEventKind.Defuse ->
                if (site != null) "${actor(event)} defused on $site" else "${actor(event)} defused the spike"
            ReplayEventKind.Unknown -> "Round event"
        }
    }

    /** What is said about a kill under its headline, "Vandal · headshot · Jett down". */
    fun detail(event: ReplayEvent, agents: Map<String, String>): String? {
        if (event.kind != ReplayEventKind.Kill) return null
        return listOfNotNull(
            event.source.nilIfBlank()?.takeUnless { event.isSpikeKill },
            "headshot".takeIf { event.headshot == true },
            event.victim?.let(agents::get)?.let { "${AgentNames.displayName(it)} down" },
        ).joinToString(" · ").nilIfBlank()
    }

    /** Full sentence for TalkBack, including teams, weapon and headshot. */
    fun spoken(event: ReplayEvent, teamInfo: ReplayTeamInfo): String {
        val actor = "${actor(event)}, ${teamInfo.name(event.slot)},"
        val site = event.site.nilIfBlank()?.let { " on site $it" }.orEmpty()
        val sentence = when (event.kind) {
            ReplayEventKind.Kill -> if (event.isSpikeKill) {
                "${victim(event)}, ${teamInfo.name(event.victimSlot)}, killed by the spike"
            } else {
                val source = event.source.nilIfBlank()?.let { " with $it" }.orEmpty()
                val headshot = if (event.headshot == true) ", headshot" else ""
                "$actor killed ${victim(event)}, ${teamInfo.name(event.victimSlot)}$source$headshot"
            }
            ReplayEventKind.Plant -> "$actor planted the spike$site"
            ReplayEventKind.Defuse -> "$actor defused the spike$site"
            ReplayEventKind.Unknown -> "Round event"
        }
        return listOfNotNull(event.time, sentence).joinToString(", ")
    }

    /** The moment and who is still alive in it. */
    fun positions(event: ReplayEvent, teamInfo: ReplayTeamInfo): String {
        val alive = event.positions.map { it.player }.filter { it.isNotEmpty() }
        val summary = spoken(event, teamInfo)
        return if (alive.isEmpty()) summary else "$summary. Alive: ${alive.joinToString(", ")}"
    }
}
