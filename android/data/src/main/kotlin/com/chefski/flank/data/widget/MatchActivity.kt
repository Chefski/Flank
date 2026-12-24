package com.chefski.flank.data.widget

import com.chefski.flank.data.facts.EventNameFormatter
import com.chefski.flank.data.facts.FlankDates
import com.chefski.flank.data.facts.MatchBoard
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3MatchStatus
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.serialization.Serializable

/** What stays the same about a followed match. */
@Serializable
data class MatchActivityAttributes(
    val matchId: Int,
    val eventName: String,
    val bestOf: Int? = null,
    val teams: List<Team>,
) {
    @Serializable
    data class Team(
        val id: Int? = null,
        val name: String,
        val tag: String? = null,
    ) {
        /** A few letters for where there is room for no more: the tag, or the start of the name. */
        val shortName: String
            get() {
                if (!tag.isNullOrEmpty()) return tag
                val words = name.split(' ').filter { it.isNotEmpty() }
                // Half the scene is called "Team something".
                val hasPrefix = words.size > 1 && words[0].equals("team", ignoreCase = true)
                return words.getOrNull(if (hasPrefix) 1 else 0)?.take(4)?.uppercase() ?: "TBD"
            }
    }

    fun team(position: Int): Team = teams.getOrNull(position) ?: Team(name = "TBD")
}

enum class MatchActivityPhase(val rawValue: String) {
    Scheduled("scheduled"),
    Delayed("delayed"),
    Live("live"),
    Break("break"),
    Ended("ended"),
    Cancelled("cancelled"),
    Unknown("unknown"),
}

enum class MatchActivityMapStatus(val rawValue: String) {
    Played("played"),
    Live("live"),
    Next("next"),

    /** The series was over before it. */
    Skipped("skipped"),
}

/**
 * One map of the series. Everything can be missing, so that a map the server knows little about
 * costs a tile rather than the whole update.
 */
@Serializable
data class MatchActivityMap(
    val name: String? = null,
    /** Rounds won, in the order of the teams. */
    val score: List<Int>? = null,
    /** A [MatchActivityMapStatus], kept as text like the phase. */
    val status: String? = null,
) {
    val knownStatus: MatchActivityMapStatus? get() = MatchActivityMapStatus.entries.firstOrNull { it.rawValue == status }
    val rounds: Pair<Int, Int>? get() = score.asPair()
}

/**
 * How a followed match stands.
 *
 * A server will send this as JSON to whatever version of the app is installed. Fields may be
 * added, as optionals, but never renamed or removed: an app that can't read an update shows
 * nothing.
 */
@Serializable
data class MatchActivityState(
    /**
     * A [MatchActivityPhase], kept as text: a new one mustn't make the update unreadable. This
     * and [updatedAt] are the two fields every update must have.
     */
    val phase: String,
    /** Maps won, in the order of the teams. */
    val series: List<Int>? = null,
    /** The maps in the order they are played, once they are picked. */
    val maps: List<MatchActivityMap>? = null,
    /** Unix seconds, as are all times here. */
    val startsAt: Long? = null,
    /** When these facts were last known to be true. */
    val updatedAt: Long,
) {
    val knownPhase: MatchActivityPhase
        get() = MatchActivityPhase.entries.firstOrNull { it.rawValue == phase } ?: MatchActivityPhase.Unknown

    val score: Pair<Int, Int>? get() = series.asPair()

    /** Whether there has been no news for a while. A final score doesn't get old. */
    fun isStale(now: Instant): Boolean = knownPhase != MatchActivityPhase.Ended &&
        Duration.between(Instant.ofEpochSecond(updatedAt), now) >= MatchActivityPlanner.staleAfter

    /** What is going on, in a word or two. */
    fun statusText(bestOf: Int?, isStale: Boolean, zone: ZoneId, locale: Locale, is24Hour: Boolean): String {
        fun time(seconds: Long) = FlankDates.time(Instant.ofEpochSecond(seconds), zone, locale, is24Hour)
        val phase = knownPhase
        return when {
            phase == MatchActivityPhase.Ended -> "Final"
            phase == MatchActivityPhase.Cancelled -> "Cancelled"
            isStale -> "Updates paused at ${time(updatedAt)}"
            phase == MatchActivityPhase.Live || phase == MatchActivityPhase.Break ->
                if (bestOf == null) "Live" else "Live · Best of $bestOf"
            phase == MatchActivityPhase.Scheduled && startsAt != null -> "Starts at ${time(startsAt)}"
            phase == MatchActivityPhase.Unknown -> "Last updated at ${time(updatedAt)}"
            else -> "Starting soon"
        }
    }
}

private fun List<Int>?.asPair(): Pair<Int, Int>? = this?.takeIf { it.size == 2 }?.let { it[0] to it[1] }

/** Turns what the app knows about a match into what to show while it is followed. */
object MatchActivityPlanner {
    /** How long before the start a match can be followed. There is nothing to see until then. */
    val leadTime: Duration = Duration.ofHours(1)

    /** Without news for this long the notification says that its updates have paused. */
    val staleAfter: Duration = Duration.ofMinutes(10)

    /** How long a final score stays. */
    val lingersFor: Duration = Duration.ofMinutes(30)

    fun canFollow(detail: V3MatchDetail, now: Instant): Boolean {
        if (detail.teams.size != 2) return false
        if (detail.mayBeLive(now)) return true
        return detail.status == V3MatchStatus.Scheduled && detail.startsAt != null &&
            Duration.between(now, detail.startsAt) <= leadTime
    }

    fun attributes(detail: V3MatchDetail): MatchActivityAttributes {
        val board = MatchBoard(detail)
        return MatchActivityAttributes(
            matchId = detail.id,
            eventName = EventNameFormatter.cardName(detail.event.name),
            bestOf = MatchBoard.bestOf(detail.format),
            teams = (0..1).map { MatchActivityAttributes.Team(board.team(it)?.id, board.name(it), board.tag(it)) },
        )
    }

    /**
     * @param previous Fills in what [detail] doesn't say.
     * @param now When [detail] was asked for.
     */
    fun state(detail: V3MatchDetail, previous: MatchActivityState? = null, now: Instant): MatchActivityState {
        val start = detail.startsAt?.epochSecond ?: previous?.startsAt
        val phase = when (detail.status) {
            V3MatchStatus.Live -> MatchActivityPhase.Live
            V3MatchStatus.Completed -> MatchActivityPhase.Ended
            V3MatchStatus.Scheduled ->
                if (start != null && start <= now.epochSecond) MatchActivityPhase.Delayed else MatchActivityPhase.Scheduled
            V3MatchStatus.Unknown -> MatchActivityPhase.Unknown
        }
        // The last score known isn't the final one.
        val known = previous.takeIf { phase != MatchActivityPhase.Ended }
        val (first, second) = detail.firstTeam?.score to detail.secondTeam?.score
        return MatchActivityState(
            phase = phase.rawValue,
            series = if (first != null && second != null) listOf(first, second) else known?.series,
            maps = maps(detail) ?: known?.maps,
            startsAt = start,
            updatedAt = now.epochSecond,
        )
    }

    /** Whether an answer took so long that a newer one overtook it. Drop it then. */
    fun isOvertaken(previous: MatchActivityState?, askedAt: Instant): Boolean =
        previous != null && askedAt.epochSecond < previous.updatedAt

    private fun maps(detail: V3MatchDetail): List<MatchActivityMap>? {
        val board = MatchBoard(detail)
        return board.listedGames.map { game ->
            val status = when (board.state(game)) {
                MatchBoard.MapState.Live -> MatchActivityMapStatus.Live
                MatchBoard.MapState.Played -> MatchActivityMapStatus.Played
                MatchBoard.MapState.UpNext, MatchBoard.MapState.Unplayed ->
                    if (detail.status == V3MatchStatus.Completed) {
                        MatchActivityMapStatus.Skipped
                    } else {
                        MatchActivityMapStatus.Next
                    }
            }
            val hasStarted = status == MatchActivityMapStatus.Live || status == MatchActivityMapStatus.Played
            val (first, second) = game.score
            MatchActivityMap(
                name = board.mapTitle(game),
                score = if (hasStarted && first != null && second != null) listOf(first, second) else null,
                status = status.rawValue,
            )
        }.takeIf { it.isNotEmpty() }
    }
}

/** What may be shown of a followed match: the score is already gone if it is a spoiler. */
data class FollowedMatch(
    val attributes: MatchActivityAttributes,
    val phase: MatchActivityPhase,
    val score: Pair<Int, Int>?,
    /** Empty while the score is hidden: a third map says the first two were split. */
    val maps: List<MatchActivityMap>,
    val isScoreHidden: Boolean,
    val isStale: Boolean,
    val status: String,
) {
    val isLive: Boolean
        get() = (phase == MatchActivityPhase.Live || phase == MatchActivityPhase.Break) && !isStale

    fun score(position: Int): Int? = score?.toList()?.getOrNull(position)

    /** Everything it shows in one sentence. */
    val spoken: String
        get() {
            val (first, second) = (0..1).map { attributes.team(it).name }
            val map = maps.firstOrNull { it.knownStatus == MatchActivityMapStatus.Live }
            return listOfNotNull(
                score?.let { "$first ${it.first}, $second ${it.second}" } ?: "$first versus $second",
                "score hidden".takeIf { isScoreHidden },
                status,
                map?.let { listOfNotNull(it.name, it.rounds?.let { (one, two) -> "$one to $two" }).joinToString(" ") },
            ).joinToString(", ")
        }

    companion object {
        /** @param hidesScore From `SpoilerSetting.hidesScore`. */
        fun of(
            attributes: MatchActivityAttributes,
            state: MatchActivityState,
            hidesScore: Boolean,
            now: Instant,
            zone: ZoneId,
            locale: Locale,
            is24Hour: Boolean,
        ): FollowedMatch {
            val phase = state.knownPhase
            val hasStarted = phase != MatchActivityPhase.Scheduled && phase != MatchActivityPhase.Delayed
            val isScoreHidden = hasStarted && hidesScore
            val isStale = state.isStale(now)
            return FollowedMatch(
                attributes = attributes,
                phase = phase,
                score = state.score.takeIf { hasStarted && !hidesScore },
                maps = if (isScoreHidden) emptyList() else state.maps.orEmpty().filter { !it.name.isNullOrEmpty() },
                isScoreHidden = isScoreHidden,
                isStale = isStale,
                status = state.statusText(attributes.bestOf, isStale, zone, locale, is24Hour),
            )
        }
    }
}
