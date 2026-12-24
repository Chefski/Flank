@file:UseSerializers(InstantSerializer::class)

package com.chefski.flank.data.model

import com.chefski.flank.data.api.InstantSerializer
import com.chefski.flank.data.api.RawValued
import com.chefski.flank.data.api.UnknownCaseSerializer
import com.chefski.flank.data.nilIfBlank
import java.time.Instant
import kotlin.math.max
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/** The `q` filter of `GET /v3/events`. */
enum class V3EventListQuery(val rawValue: String) {
    Live("live"),
    Upcoming("upcoming"),
    Completed("completed"),
    ;

    /** VLR.GG only pages its completed events; the other lists come back whole. */
    val supportsPagination: Boolean get() = this == Completed
}

@Serializable(with = V3EventStatus.Serializer::class)
enum class V3EventStatus(override val rawValue: String) : RawValued {
    Upcoming("upcoming"),
    Ongoing("ongoing"),
    Completed("completed"),
    Unknown("unknown"),
    ;

    internal object Serializer : UnknownCaseSerializer<V3EventStatus>(entries, Unknown)
}

/** A prize amount. [display] is VLR.GG's own text, e.g. "$250,000" or "TBD". */
@Serializable
data class V3EventMoney(
    val amount: Long? = null,
    val currency: String? = null,
    val display: String? = null,
) {
    /** The text worth showing, leaving out empty and placeholder values. */
    val displayText: String?
        get() = display.nilIfBlank()?.takeUnless { it.equals("TBD", ignoreCase = true) || it == "$0" || it == "-" }
}

@Serializable
data class V3EventSummary(
    override val id: Int,
    val name: String,
    val status: V3EventStatus,
    val prize: V3EventMoney = V3EventMoney(),
    @SerialName("date_text") val dateText: String? = null,
    @SerialName("region_code") val regionCode: String? = null,
    val url: String,
    val image: V3Image = V3Image.Empty,
) : Identifiable

@Serializable
data class V3EventCalendarLinks(
    val google: String? = null,
    val apple: String? = null,
    val subscription: String? = null,
    val download: String? = null,
)

@Serializable
data class V3EventStage(
    val name: String,
    val slug: String? = null,
    @SerialName("date_text") val dateText: String? = null,
    val url: String? = null,
    val active: Boolean? = null,
) {
    val id: String get() = slug ?: name
}

@Serializable
data class V3EventPlayer(
    val id: Int,
    val name: String,
    @SerialName("country_code") val countryCode: String? = null,
)

@Serializable
data class V3EventTeam(
    val team: V3TeamRef,
    val players: List<V3EventPlayer> = emptyList(),
    val qualification: String? = null,
    @SerialName("qualification_url") val qualificationUrl: String? = null,
)

@Serializable
data class V3EventPrize(
    val placement: String,
    val prize: V3EventMoney = V3EventMoney(),
    val team: V3TeamRef? = null,
) {
    /** What the place is worth, without who took it. */
    val withoutTeam: V3EventPrize get() = copy(team = null)
}

/** A standings table VLR.GG renders as plain columns, e.g. a league's season table. */
@Serializable
data class V3EventStandingTable(
    val stage: String? = null,
    val columns: List<String> = emptyList(),
    val rows: List<List<String?>> = emptyList(),
)

@Serializable(with = V3EventGroupTeamState.Serializer::class)
enum class V3EventGroupTeamState(override val rawValue: String) : RawValued {
    Advanced("advanced"),
    Eliminated("eliminated"),
    Active("active"),
    Unknown("unknown"),
    ;

    internal object Serializer : UnknownCaseSerializer<V3EventGroupTeamState>(entries, Unknown)
}

@Serializable
data class V3EventGroupTeam(
    val rank: Int,
    val team: V3TeamRef,
    val state: V3EventGroupTeamState,
    @SerialName("series_wins") val seriesWins: Int? = null,
    @SerialName("series_losses") val seriesLosses: Int? = null,
    @SerialName("maps_won") val mapsWon: Int? = null,
    @SerialName("maps_lost") val mapsLost: Int? = null,
    @SerialName("rounds_won") val roundsWon: Int? = null,
    @SerialName("rounds_lost") val roundsLost: Int? = null,
    @SerialName("round_differential") val roundDifferential: Int? = null,
) {
    /** A won–lost pair, such as series or maps. */
    data class Record(val won: Int, val lost: Int)

    data class Standing(val series: Record?, val maps: Record?, val roundDifferential: Int?)

    /**
     * The row's figures as shown in the standings table.
     *
     * API builds before the group-table fix read vlr.gg's columns one place to the left:
     * maps came back as the series record, rounds as maps, and the round differential as
     * `rounds_won` with no `rounds_lost`. That shape is recognised here so the table is
     * right whichever API version answers.
     */
    val standing: Standing
        get() {
            if (isShiftedLegacyRow) {
                // The "maps" fields hold rounds, so they give the differential when the
                // shifted `rounds_won` is missing.
                return Standing(null, record(seriesWins, seriesLosses), roundsWon ?: difference(mapsWon, mapsLost))
            }
            return Standing(
                series = record(seriesWins, seriesLosses),
                maps = record(mapsWon, mapsLost),
                roundDifferential = roundDifferential ?: difference(roundsWon, roundsLost),
            )
        }

    /**
     * Whether this row came from the old, shifted parser. Two signs, either enough: the
     * differential landed in `rounds_won` with no `rounds_lost`; or the "maps" total is more
     * than five maps per series played, which no real row can be, because it's really rounds
     * (this also catches rows whose differential cell was blank, so nothing landed in
     * `rounds_won`).
     */
    val isShiftedLegacyRow: Boolean
        get() {
            if (roundsLost != null || roundDifferential != null || mapsWon == null || mapsLost == null) return false
            if (roundsWon != null) return true
            if (seriesWins == null || seriesLosses == null) return false
            return mapsWon + mapsLost > 5 * max(seriesWins + seriesLosses, 1)
        }

    private fun record(won: Int?, lost: Int?): Record? = if (won == null || lost == null) null else Record(won, lost)

    private fun difference(won: Int?, lost: Int?): Int? = if (won == null || lost == null) null else won - lost
}

/** A match inside an event's group or bracket. Lighter than [V3Match]: no event or status. */
@Serializable
data class V3EventMatch(
    override val id: Int,
    val url: String,
    @SerialName("starts_at") val startsAt: Instant? = null,
    @SerialName("date_text") val dateText: String? = null,
    @SerialName("status_text") val statusText: String? = null,
    val series: String? = null,
    val format: String? = null,
    @SerialName("has_stream") val hasStream: Boolean? = null,
    val teams: List<V3TeamRef> = emptyList(),
) : Identifiable {
    val firstTeam: V3TeamRef? get() = teams.getOrNull(0)
    val secondTeam: V3TeamRef? get() = teams.getOrNull(1)
    val isDecided: Boolean get() = teams.any { it.isWinner }
}

@Serializable
data class V3EventGroup(
    val id: Int? = null,
    val name: String,
    val teams: List<V3EventGroupTeam> = emptyList(),
    val matches: List<V3EventMatch> = emptyList(),
) {
    /** The group's own name, or null for the API's placeholders for an unnamed group. */
    val displayName: String?
        get() = name.nilIfBlank()?.takeUnless { it.lowercase() in setOf("unknown", "standings") }
}

@Serializable
data class V3EventBracketRound(
    val name: String,
    val matches: List<V3EventMatch> = emptyList(),
)

@Serializable
data class V3EventBracket(
    /** "upper", "lower" or "main"; kept as a string so a new bracket kind still decodes. */
    val type: String,
    val rounds: List<V3EventBracketRound> = emptyList(),
)

@Serializable
data class V3EventDetail(
    override val id: Int,
    val name: String,
    val series: String? = null,
    val subtitle: String? = null,
    @SerialName("date_text") val dateText: String? = null,
    val prize: V3EventMoney = V3EventMoney(),
    val location: String? = null,
    @SerialName("region_code") val regionCode: String? = null,
    val url: String,
    val image: V3Image = V3Image.Empty,
    val calendar: V3EventCalendarLinks = V3EventCalendarLinks(),
    val stages: List<V3EventStage> = emptyList(),
    @SerialName("active_stage") val activeStage: V3EventStage? = null,
    val teams: List<V3EventTeam> = emptyList(),
    val prizes: List<V3EventPrize> = emptyList(),
    val standings: List<V3EventStandingTable> = emptyList(),
    val groups: List<V3EventGroup> = emptyList(),
    val brackets: List<V3EventBracket> = emptyList(),
) : Identifiable {
    /** Whether the stage-specific sections (groups, tables, brackets) have anything to show. */
    val hasStageContent: Boolean
        get() = groups.any { it.teams.isNotEmpty() } ||
            standings.any { it.rows.isNotEmpty() } ||
            brackets.any { bracket -> bracket.rounds.any { it.matches.isNotEmpty() } }
}

@Serializable
data class V3EventAgentUsage(
    val agent: String,
    @SerialName("usage_percent") val usagePercent: Double? = null,
)

@Serializable
data class V3EventPlayerStats(
    val player: V3PlayerRef,
    @SerialName("country_code") val countryCode: String? = null,
    val organization: String? = null,
    val agents: List<V3EventAgentUsage> = emptyList(),
    @SerialName("maps_played") val mapsPlayed: Int? = null,
    @SerialName("rounds_played") val roundsPlayed: Int? = null,
    val rating: Double? = null,
    @SerialName("average_combat_score") val averageCombatScore: Double? = null,
    @SerialName("kill_death_ratio") val killDeathRatio: Double? = null,
    @SerialName("kast_percent") val kastPercent: Double? = null,
    @SerialName("average_damage_per_round") val averageDamagePerRound: Double? = null,
    @SerialName("kills_per_round") val killsPerRound: Double? = null,
    @SerialName("headshot_percent") val headshotPercent: Double? = null,
    @SerialName("clutch_success_percent") val clutchSuccessPercent: Double? = null,
    val kills: Int? = null,
    val deaths: Int? = null,
    val assists: Int? = null,
    @SerialName("first_kills") val firstKills: Int? = null,
    @SerialName("first_deaths") val firstDeaths: Int? = null,
) : Identifiable {
    override val id: String get() = player.identityKey
}

@Serializable
data class V3EventStatsData(
    val players: List<V3EventPlayerStats> = emptyList(),
)
