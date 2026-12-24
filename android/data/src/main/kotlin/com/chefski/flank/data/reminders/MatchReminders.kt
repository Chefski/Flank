package com.chefski.flank.data.reminders

import com.chefski.flank.data.api.InstantSerializer
import com.chefski.flank.data.model.FavoriteTeam
import com.chefski.flank.data.model.FavoriteTeamMatcher
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.nilIfBlank
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.Serializable

/** How long before a favourite team's match its reminder fires. */
enum class MatchReminderLeadTime(
    val minutes: Int,
    /** Its name in Settings. */
    val title: String,
    /** Ends the notification title, e.g. "Sentinels vs NRG starts in 15 min". */
    val startsPhrase: String,
) {
    AtStart(0, "At start", "starts now"),
    FifteenMinutes(15, "15 min before", "starts in 15 min"),
    OneHour(60, "1 hour before", "starts in 1 hour"),
    ;

    val duration: Duration get() = Duration.ofMinutes(minutes.toLong())

    companion object {
        val Default = FifteenMinutes

        fun of(minutes: Int): MatchReminderLeadTime? = entries.firstOrNull { it.minutes == minutes }
    }
}

/**
 * The parts of an upcoming match a reminder needs, kept apart from [V3Match] so the planning
 * logic can be tested without decoding API payloads.
 */
data class MatchReminderCandidate(
    val matchId: Int,
    val status: V3MatchStatus,
    val startsAt: Instant?,
    val eventName: String,
    val teams: List<Team>,
) {
    @Serializable
    data class Team(val id: Int? = null, val name: String)

    constructor(match: V3Match) : this(
        matchId = match.id,
        status = match.status,
        startsAt = match.startsAt,
        eventName = match.event.name,
        teams = match.teams.map { Team(it.id, it.name) },
    )
}

/** A notification to schedule for one match. Can be saved with what schedules it. */
@Serializable
data class MatchReminder(
    val identifier: String,
    val matchId: Int,
    @Serializable(with = InstantSerializer::class) val fireDate: Instant,
    val title: String,
    val body: String,
    /**
     * The match's teams, so a reminder can be checked against favourites without the upcoming
     * list.
     */
    val teams: List<MatchReminderCandidate.Team> = emptyList(),
) {
    /** The title for when the reminder comes [late], which mustn't get the time wrong. */
    fun title(late: Duration): String {
        val lead = MatchReminderLeadTime.entries.firstOrNull { title.endsWith(it.startsPhrase) }
        if (lead == null || late < Duration.ofMinutes(2)) return title
        val left = lead.minutes - late.toMinutes()
        return title.removeSuffix(lead.startsPhrase) + if (left > 0) "starts in $left min" else "has started"
    }
}

/** Decides which match reminders should be pending. */
object MatchReminderPlanner {
    /** Far more matches than anyone is reminded of, and few enough to schedule at once. */
    const val PENDING_LIMIT = 60

    /** What to take away and what to schedule, so that only what changed is touched. */
    data class Changes(val cancelled: List<MatchReminder>, val added: List<MatchReminder>)

    fun identifier(matchId: Int): String = "match-$matchId"

    /**
     * Reminders for scheduled matches involving a favourite team whose reminder time is still
     * ahead, nearest first, capped at [limit].
     */
    fun plan(
        candidates: List<MatchReminderCandidate>,
        favorites: List<FavoriteTeam>,
        leadTime: MatchReminderLeadTime,
        now: Instant,
        limit: Int = PENDING_LIMIT,
    ): List<MatchReminder> {
        if (favorites.isEmpty() || limit <= 0) return emptyList()
        val matcher = FavoriteTeamMatcher(favorites)
        return candidates
            .filter { it.status == V3MatchStatus.Scheduled && it.teams.any { team -> matcher.matches(team.id, team.name) } }
            .mapNotNull { candidate ->
                val fireDate = candidate.startsAt?.minus(leadTime.duration)?.takeIf { it > now }
                    ?: return@mapNotNull null
                MatchReminder(
                    identifier = identifier(candidate.matchId),
                    matchId = candidate.matchId,
                    fireDate = fireDate,
                    title = title(candidate, leadTime),
                    body = candidate.eventName,
                    teams = candidate.teams,
                )
            }
            .distinctBy { it.matchId }
            .sortedWith(compareBy({ it.fireDate }, { it.matchId }))
            .take(limit)
    }

    /** What turns the [pending] reminders into the [desired] ones. */
    fun changes(pending: List<MatchReminder>, desired: List<MatchReminder>): Changes {
        val wanted = desired.toSet()
        val known = pending.toSet()
        return Changes(cancelled = pending.filter { it !in wanted }, added = desired.filter { it !in known })
    }

    /**
     * The pending reminders of teams that are no longer favourites. The only ones to cancel
     * without an upcoming list at all: "no data" isn't "no matches", so the rest stay.
     */
    fun unfollowed(pending: List<MatchReminder>, favorites: List<FavoriteTeam>): List<MatchReminder> {
        val matcher = FavoriteTeamMatcher(favorites)
        return pending.filterNot { it.teams.any { team -> matcher.matches(team.id, team.name) } }
    }

    private fun title(candidate: MatchReminderCandidate, leadTime: MatchReminderLeadTime): String {
        val (first, second) = (0..1).map { candidate.teams.getOrNull(it)?.name.nilIfBlank() ?: "TBD" }
        return "$first vs $second ${leadTime.startsPhrase}"
    }
}
