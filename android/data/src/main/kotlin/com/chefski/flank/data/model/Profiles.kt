package com.chefski.flank.data.model

import com.chefski.flank.data.api.TolerantSerializer
import com.chefski.flank.data.nilIfBlank
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class V2ProfileCollection<Value>(
    val segments: List<Value>,
)


@Serializable
data class V2TeamRating(
    val rank: String? = null,
    val rating: String? = null,
    @SerialName("peak_rating") val peakRating: String? = null,
    val streak: String? = null,
) {
    private val winsAndLosses: Pair<String, String>?
        get() = streak?.let(streakPattern::find)?.destructured?.let { (wins, losses) -> wins to losses }

    /**
     * The API's `streak` is the team's win–loss record, as "103W 61L" (or "103W61L" from
     * older deployments). Shown like the rankings list does: "103–61".
     */
    val record: String?
        get() {
            val streak = streak.nilIfBlank() ?: return null
            if (!streakPattern.matches(streak)) return streak
            return winsAndLosses?.let { (wins, losses) -> "$wins–$losses" }
        }

    /** From 0 to 1. */
    val winRate: Double?
        get() {
            val (wins, losses) = winsAndLosses?.let { it.first.toDouble() to it.second.toDouble() } ?: return null
            return if (wins + losses > 0) wins / (wins + losses) else null
        }

    val hasNumbers: Boolean get() = record != null || rating.nilIfBlank() != null

    private companion object {
        val streakPattern = Regex("""(\d+)\s*W\s*(\d+)\s*L""")
    }
}

@Serializable
data class V2TeamRosterMember(
    val id: String? = null,
    val url: String? = null,
    val alias: String,
    @SerialName("real_name") val realName: String? = null,
    val avatar: String? = null,
    val country: String? = null,
    @SerialName("is_captain") val isCaptain: Boolean? = null,
    val role: String? = null,
    @SerialName("is_staff") val isStaff: Boolean? = null,
    /** Only sent by `/v2/team/{id}/roster` for former and benched members. */
    @SerialName("date_joined") val dateJoined: String? = null,
    @SerialName("date_left") val dateLeft: String? = null,
) {
    val identityKey: String get() = id ?: url ?: alias

    /** The player's page in the app, when they have one. */
    val numericId: Int? get() = id?.toIntOrNull()

    /**
     * vlr.gg's staff heading isn't always recognised by the scraper, so coaches and analysts
     * can arrive among the players; their role text gives them away.
     */
    val isStaffMember: Boolean get() = isStaff == true || hasRole(staffRoles)

    val isSubstitute: Boolean get() = hasRole(substituteRoles)

    private fun hasRole(names: List<String>): Boolean {
        val role = role?.lowercase() ?: return false
        return names.any { it in role }
    }

    private companion object {
        val staffRoles = listOf("coach", "analyst", "manager", "staff", "performance", "psycholog")
        val substituteRoles = listOf("sub", "stand-in", "stand in", "inactive", "reserve")
    }
}

@Serializable
data class V2EventPlacement(
    val event: String,
    val series: String? = null,
    val placement: String? = null,
    val prize: String? = null,
    val team: String? = null,
    val date: String? = null,
    val url: String? = null,
) {
    val identityKey: String
        get() = listOf(url, event, series, placement, team, date).joinToString("|") { it.orEmpty() }
}

@Serializable
data class V2TeamProfile(
    val id: String,
    val name: String,
    val tag: String? = null,
    val logo: String? = null,
    @SerialName("logo_light") val logoLight: String? = null,
    @SerialName("logo_dark") val logoDark: String? = null,
    val country: String? = null,
    @SerialName("country_name") val countryName: String? = null,
    val rating: V2TeamRating? = null,
    val roster: List<V2TeamRosterMember> = emptyList(),
    @SerialName("event_placements") val eventPlacements: List<V2EventPlacement> = emptyList(),
    @SerialName("total_winnings") val totalWinnings: String? = null,
)

@Serializable
data class V2TeamFixtureTeam(
    val name: String? = null,
    val tag: String? = null,
    val logo: String? = null,
)

/** A card from the team page's match list (`/v2/team/{id}/schedule`). */
@Serializable
data class V2TeamFixture(
    @SerialName("match_id") val matchId: String,
    val url: String? = null,
    /** Only the series line of the card, e.g. "UBQF"; the event name is not sent. */
    val event: String? = null,
    /** `yyyy/MM/dd` as vlr.gg renders it, in the zone vlr.gg chose for the scraper. */
    val date: String? = null,
    val time: String? = null,
    val eta: String? = null,
    val team1: V2TeamFixtureTeam,
    val team2: V2TeamFixtureTeam,
) {
    val numericId: Int? get() = matchId.toIntOrNull()
}

/** One row of `/v2/team/{id}/stats`. */
@Serializable
data class V2TeamMapStat(
    val map: String,
    val games: Int? = null,
    @SerialName("win_pct") val winPercent: String? = null,
    val wins: Int? = null,
    val losses: Int? = null,
    @SerialName("atk_first") val attackFirst: Int? = null,
    @SerialName("def_first") val defenseFirst: Int? = null,
    @SerialName("atk_rwin_pct") val attackRoundWinPercent: String? = null,
    @SerialName("atk_rw") val attackRoundsWon: Int? = null,
    @SerialName("atk_rl") val attackRoundsLost: Int? = null,
    @SerialName("def_rwin_pct") val defenseRoundWinPercent: String? = null,
    @SerialName("def_rw") val defenseRoundsWon: Int? = null,
    @SerialName("def_rl") val defenseRoundsLost: Int? = null,
)

/**
 * The single segment of `/v2/team/{id}/roster`. Its raw `transactions` list is ignored; the
 * Transfers section loads those itself.
 */
@Serializable
data class V2TeamGroupedRoster(
    val active: List<V2TeamRosterMember> = emptyList(),
    val staff: List<V2TeamRosterMember> = emptyList(),
    val former: List<V2TeamRosterMember> = emptyList(),
    val benched: List<V2TeamRosterMember> = emptyList(),
)

@Serializable
data class V2TeamTransactionPlayer(
    val name: String? = null,
    val id: String? = null,
    val url: String? = null,
    val avatar: String? = null,
    val country: String? = null,
)

/** One row of `/v2/team/{id}/transactions`. */
@Serializable
data class V2TeamTransaction(
    val date: String? = null,
    val action: String? = null,
    val player: V2TeamTransactionPlayer? = null,
    val role: String? = null,
)


@Serializable
data class V2PlayerTeam(
    val name: String? = null,
    val joined: String? = null,
)

@Serializable
data class V2PlayerPastTeam(
    val name: String,
    /** What they were there as when it wasn't as a regular player, such as "stand-in". */
    val tag: String? = null,
    /** "March 2021 – September 2024", "left in June 2020" or "joined in June 2026". */
    val dates: String? = null,
    val logo: String? = null,
)

@Serializable
data class V2PlayerAgentStat(
    val agent: String,
    @SerialName("usage_pct") val usagePercent: String? = null,
    val rating: String? = null,
    @SerialName("acs") val averageCombatScore: String? = null,
    @SerialName("kd") val killDeathRatio: String? = null,
    @SerialName("adr") val averageDamagePerRound: String? = null,
) {
    val share: String? get() = usagePercent.nilIfBlank()?.let { "$it of maps" }
}

@Serializable
data class V2PlayerProfile(
    val id: String,
    val name: String,
    @SerialName("real_name") val realName: String? = null,
    val avatar: String? = null,
    val country: String? = null,
    @SerialName("current_team") val currentTeam: V2PlayerTeam? = null,
    @SerialName("past_teams") val pastTeams: List<V2PlayerPastTeam> = emptyList(),
    @SerialName("agent_stats") val agentStats: List<V2PlayerAgentStat> = emptyList(),
    @SerialName("event_placements") val eventPlacements: List<V2EventPlacement> = emptyList(),
    @SerialName("total_winnings") val totalWinnings: String? = null,
)


@Serializable
data class V2ProfileMatchTeam(
    val name: String,
    val logo: String? = null,
)

/** The tidier copy of a match that newer API builds nest inside each row. */
@Serializable
data class V2ProfileMatchListing(
    val event: Event? = null,
    val teams: List<Team> = emptyList(),
    val display: Display? = null,
) {
    @Serializable
    data class Event(
        val name: String? = null,
        val stage: String? = null,
        val series: String? = null,
    )

    @Serializable
    data class Team(
        val name: String? = null,
        val logo: String? = null,
    )

    @Serializable
    data class Display(
        val date: String? = null,
    )

    internal object Tolerant : TolerantSerializer<V2ProfileMatchListing>(serializer())
}

@Serializable
data class V2ProfileMatch(
    @SerialName("match_id") val matchId: String,
    val url: String? = null,
    val event: String? = null,
    val date: String? = null,
    val time: String? = null,
    val team1: V2ProfileMatchTeam,
    val team2: V2ProfileMatchTeam,
    val score: String? = null,
    val result: String? = null,
    // Only makes the row nicer, so it must never cost the row.
    @SerialName("match")
    @Serializable(with = V2ProfileMatchListing.Tolerant::class)
    val listing: V2ProfileMatchListing? = null,
) {
    val numericId: Int? get() = matchId.toIntOrNull()
}
