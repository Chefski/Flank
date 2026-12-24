package com.chefski.flank.data.facts

import com.chefski.flank.data.model.V3EventMatch
import com.chefski.flank.data.model.V3EventRef
import com.chefski.flank.data.model.V3GameStatus
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.data.nilIfBlank
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/**
 * What a row or card needs to know about a match, whichever payload it came from, and how to
 * say it.
 */
data class MatchFacts(
    val matchId: Int,
    val status: V3MatchStatus,
    val startsAt: Instant?,
    /** False when [startsAt] is only good for its day. */
    val hasStartTime: Boolean = startsAt != null,
    val teams: List<V3TeamRef>,
    val event: V3EventRef,
    /** The map being played, "Lotus", or whatever progress the list reports. */
    val currentMap: String? = null,
    /** "Bo3" as the API writes it. */
    val format: String? = null,
    /** The result was taken out because it would be a spoiler; see `SpoilerGuard`. */
    val isResultHidden: Boolean = false,
) {
    /** @param zone Where the reader is, for a match with only a printed day. */
    constructor(match: V3Match, zone: ZoneId = ZoneId.systemDefault()) : this(match, match.schedule(zone))

    private constructor(match: V3Match, schedule: MatchSchedule?) : this(
        matchId = match.id,
        status = match.status,
        startsAt = schedule?.startsAt,
        hasStartTime = schedule?.hasTime ?: false,
        teams = match.teams,
        event = match.event,
        // Live lists sometimes say more than "LIVE" here, such as the map.
        currentMap = match.statusText.nilIfBlank()
            ?.takeIf { match.status == V3MatchStatus.Live && !it.equals("live", ignoreCase = true) },
    )

    constructor(detail: V3MatchDetail) : this(
        matchId = detail.id,
        status = detail.status,
        startsAt = detail.startsAt,
        teams = detail.teams,
        event = detail.event,
        currentMap = detail.games
            .firstOrNull { detail.status == V3MatchStatus.Live && it.status == V3GameStatus.InProgress }
            ?.let { it.mapName.nilIfBlank() ?: "Map ${it.number}" },
        format = detail.format.nilIfBlank(),
    )

    /** Bracket entries carry no status, so it is read from the scores. */
    constructor(match: V3EventMatch) : this(
        matchId = match.id,
        status = when {
            match.isDecided -> V3MatchStatus.Completed
            match.statusText?.contains("live", ignoreCase = true) == true -> V3MatchStatus.Live
            match.teams.any { it.score != null } -> V3MatchStatus.Unknown
            else -> V3MatchStatus.Scheduled
        },
        startsAt = match.startsAt,
        teams = match.teams,
        event = V3EventRef(name = "", series = match.series),
        format = match.format.nilIfBlank(),
    )

    /**
     * Everything but how it went. The map being played goes too: a third map says the first two
     * were split.
     */
    val withoutResult: MatchFacts
        get() = copy(teams = teams.map { it.withoutResult }, currentMap = null, isResultHidden = true)

    val first: V3TeamRef? get() = teams.getOrNull(0)
    val second: V3TeamRef? get() = teams.getOrNull(1)

    fun team(position: Int): V3TeamRef? = if (position == 0) first else second

    val hasScore: Boolean
        get() = status != V3MatchStatus.Scheduled && (first?.score != null || second?.score != null)

    /** The side that lost, when the API marks exactly one side as the winner. */
    val loser: Int?
        get() {
            val (one, two) = (first?.isWinner == true) to (second?.isWinner == true)
            return if (status != V3MatchStatus.Completed || one == two) null else if (one) 1 else 0
        }

    /**
     * The side the card takes its colour from: the winner, whoever is ahead, or else the first
     * team that is known.
     */
    val leader: Int
        get() {
            loser?.let { return 1 - it }
            val (one, two) = first?.score to second?.score
            if (hasScore && one != null && two != null && one != two) return if (one > two) 0 else 1
            return if (isUndecidedTeam(first?.name) && !isUndecidedTeam(second?.name)) 1 else 0
        }

    val stage: String?
        get() = listOfNotNull(event.stage.nilIfBlank(), event.series.nilIfBlank()).joinToString(" · ").nilIfBlank()

    /** The one line about the event. An event's own page already shows its name. */
    fun eventLine(hidesName: Boolean): String =
        if (hidesName) stage ?: "Match" else EventNameFormatter.cardName(event.name)

    /**
     * Where in the event this match sits and how long it can go: worth a line once the match has
     * its own page.
     */
    fun detailLine(hidesEventName: Boolean): String? {
        val length = format?.let { format -> MatchBoard.bestOf(format)?.let { "Best of $it" } ?: format }
        return listOfNotNull(stage.takeUnless { hidesEventName }, length).joinToString(" · ").nilIfBlank()
    }

    /** Whole minutes until the start while it is less than an hour away. */
    fun minutesToStart(now: Instant): Int? {
        if (status != V3MatchStatus.Scheduled || !hasStartTime || startsAt == null) return null
        val seconds = Duration.between(now, startsAt).toMillis() / 1000.0
        return if (seconds > 0 && seconds < 3600) (seconds / 60).roundToInt().coerceAtLeast(1) else null
    }

    /** The card's bottom line. */
    fun statusLine(now: Instant, zone: ZoneId, locale: Locale, is24Hour: Boolean): String = when (status) {
        V3MatchStatus.Live -> currentMap?.let { "Live · $it" } ?: "Live"
        V3MatchStatus.Completed -> "Final"
        V3MatchStatus.Scheduled, V3MatchStatus.Unknown -> {
            val minutes = minutesToStart(now)
            when {
                minutes != null -> "Starts in $minutes min"
                startsAt == null ->
                    if (status == V3MatchStatus.Scheduled) "Date to be decided" else status.displayName
                else -> {
                    val day = MatchDay.title(startsAt, now, zone, locale)
                    if (hasStartTime) "$day ${FlankDates.time(startsAt, zone, locale, is24Hour)}" else day
                }
            }
        }
    }

    private val spokenScore: String?
        get() {
            val (one, two) = first?.score to second?.score
            return when {
                one != null && two != null -> "score $one to $two"
                one != null -> "${first?.name.orEmpty()} score $one"
                two != null -> "${second?.name.orEmpty()} score $two"
                else -> null
            }
        }

    /** Everything the row or card shows, plus the full event name, in one sentence. */
    fun accessibilityLabel(now: Instant, zone: ZoneId, locale: Locale, is24Hour: Boolean): String {
        val one = first?.name.nilIfBlank() ?: "Team to be decided"
        val two = second?.name.nilIfBlank() ?: "Team to be decided"
        val statusLine = statusLine(now, zone, locale, is24Hour)
        val parts = buildList {
            when (status) {
                V3MatchStatus.Live, V3MatchStatus.Completed -> {
                    add(statusLine)
                    add("$one versus $two")
                    add(spokenScore ?: if (isResultHidden) "result hidden" else "score unavailable")
                    loser?.let { team(1 - it)?.name }?.let { add("$it won") }
                    if (status == V3MatchStatus.Completed && startsAt != null) {
                        add(MatchDay.title(startsAt, now, zone, locale))
                    }
                }
                V3MatchStatus.Scheduled, V3MatchStatus.Unknown -> {
                    add("$one versus $two")
                    // Scores can arrive before anything says whether the match is on or over.
                    if (hasScore) spokenScore?.let(::add)
                    add(statusLine)
                    if (minutesToStart(now) != null && startsAt != null) {
                        add(FlankDates.time(startsAt, zone, locale, is24Hour))
                    }
                }
            }
            listOf(event.name, event.stage, event.series).mapNotNullTo(this) { it.nilIfBlank() }
        }
        return parts.joinToString(", ")
    }
}
