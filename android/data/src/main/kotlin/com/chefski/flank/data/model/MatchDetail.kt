@file:UseSerializers(InstantSerializer::class)

package com.chefski.flank.data.model

import com.chefski.flank.data.api.InstantSerializer
import com.chefski.flank.data.api.RawValued
import com.chefski.flank.data.api.UnknownCaseSerializer
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

@Serializable
data class V3Stream(
    val name: String,
    val url: String,
    val platform: String? = null,
    @SerialName("country_code") val countryCode: String? = null,
    val embedded: Boolean = false,
    @SerialName("site_id") val siteId: String? = null,
)

@Serializable
data class V3Vod(
    val name: String,
    val url: String,
    val platform: String? = null,
    @SerialName("map_number") val mapNumber: Int? = null,
)

@Serializable
data class V3Score(
    val team1: Int? = null,
    val team2: Int? = null,
)

@Serializable
data class V3TeamSideScore(
    val total: Int? = null,
    val attack: Int? = null,
    val defense: Int? = null,
    val overtime: Int? = null,
)

@Serializable
data class V3MapSideScores(
    val team1: V3TeamSideScore = V3TeamSideScore(),
    val team2: V3TeamSideScore = V3TeamSideScore(),
)

@Serializable
data class V3MapPick(
    val slot: String? = null,
    val team: V3TeamRef? = null,
)

@Serializable
data class V3PlayerSideStats(
    val rating: Double? = null,
    @SerialName("average_combat_score") val averageCombatScore: Double? = null,
    val kills: Int? = null,
    val deaths: Int? = null,
    val assists: Int? = null,
    @SerialName("kill_death_differential") val killDeathDifferential: Int? = null,
    @SerialName("kast_percent") val kastPercent: Double? = null,
    @SerialName("average_damage_per_round") val averageDamagePerRound: Double? = null,
    @SerialName("headshot_percent") val headshotPercent: Double? = null,
    @SerialName("first_kills") val firstKills: Int? = null,
    @SerialName("first_deaths") val firstDeaths: Int? = null,
    @SerialName("first_kill_differential") val firstKillDifferential: Int? = null,
)

@Serializable
data class V3MapPlayerStats(
    val rating: Double? = null,
    @SerialName("average_combat_score") val averageCombatScore: Double? = null,
    val kills: Int? = null,
    val deaths: Int? = null,
    val assists: Int? = null,
    @SerialName("kill_death_differential") val killDeathDifferential: Int? = null,
    @SerialName("kast_percent") val kastPercent: Double? = null,
    @SerialName("average_damage_per_round") val averageDamagePerRound: Double? = null,
    @SerialName("headshot_percent") val headshotPercent: Double? = null,
    @SerialName("first_kills") val firstKills: Int? = null,
    @SerialName("first_deaths") val firstDeaths: Int? = null,
    @SerialName("first_kill_differential") val firstKillDifferential: Int? = null,
    val player: V3PlayerRef,
    @SerialName("country_code") val countryCode: String? = null,
    @SerialName("team_tag") val teamTag: String? = null,
    val agent: String? = null,
    @SerialName("agent_slug") val agentSlug: String? = null,
    val attack: V3PlayerSideStats = V3PlayerSideStats(),
    val defense: V3PlayerSideStats = V3PlayerSideStats(),
)

@Serializable
data class V3GamePlayers(
    val team1: List<V3MapPlayerStats> = emptyList(),
    val team2: List<V3MapPlayerStats> = emptyList(),
)

@Serializable(with = V3GameStatus.Serializer::class)
enum class V3GameStatus(override val rawValue: String) : RawValued {
    Scheduled("scheduled"),
    InProgress("in_progress"),
    Completed("completed"),
    Unknown("unknown"),
    ;

    internal object Serializer : UnknownCaseSerializer<V3GameStatus>(entries, Unknown)
}

@Serializable(with = V3RoundWinner.Serializer::class)
enum class V3RoundWinner(override val rawValue: String) : RawValued {
    Team1("team1"),
    Team2("team2"),
    Unknown("unknown"),
    ;

    /** 0 or 1, as in the match's teams. */
    val position: Int?
        get() = when (this) {
            Team1 -> 0
            Team2 -> 1
            Unknown -> null
        }

    internal object Serializer : UnknownCaseSerializer<V3RoundWinner>(entries, Unknown)
}

@Serializable(with = V3Side.Serializer::class)
enum class V3Side(override val rawValue: String) : RawValued {
    Attack("attack"),
    Defense("defense"),
    Unknown("unknown"),
    ;

    internal object Serializer : UnknownCaseSerializer<V3Side>(entries, Unknown)
}

@Serializable
data class V3Round(
    val number: Int,
    val winner: V3RoundWinner,
    val side: V3Side,
    val method: String? = null,
    @SerialName("method_code") val methodCode: String? = null,
    @SerialName("method_icon_url") val methodIconUrl: String? = null,
    @SerialName("score_after") val scoreAfter: V3Score = V3Score(),
)

@Serializable
data class V3Matchup(
    val opponent: V3PlayerRef,
    val kills: Int? = null,
    val deaths: Int? = null,
    val differential: Int? = null,
)

@Serializable
data class V3KillMatrixRow(
    val player: V3PlayerRef,
    @SerialName("team_tag") val teamTag: String? = null,
    val matchups: List<V3Matchup> = emptyList(),
)

@Serializable
data class V3MultiKills(
    val two: Int? = null,
    val three: Int? = null,
    val four: Int? = null,
    val five: Int? = null,
)

@Serializable
data class V3Clutches(
    @SerialName("one_vs_one") val oneVsOne: Int? = null,
    @SerialName("one_vs_two") val oneVsTwo: Int? = null,
    @SerialName("one_vs_three") val oneVsThree: Int? = null,
    @SerialName("one_vs_four") val oneVsFour: Int? = null,
    @SerialName("one_vs_five") val oneVsFive: Int? = null,
)

@Serializable
data class V3AdvancedPlayerStats(
    val player: V3PlayerRef,
    @SerialName("team_tag") val teamTag: String? = null,
    val agent: String? = null,
    @SerialName("agent_slug") val agentSlug: String? = null,
    @SerialName("multi_kills") val multiKills: V3MultiKills = V3MultiKills(),
    val clutches: V3Clutches = V3Clutches(),
    @SerialName("economy_rating") val economyRating: Int? = null,
    val plants: Int? = null,
    val defuses: Int? = null,
)

@Serializable
data class V3Performance(
    @SerialName("kill_matrix") val killMatrix: List<V3KillMatrixRow> = emptyList(),
    @SerialName("advanced_stats") val advancedStats: List<V3AdvancedPlayerStats> = emptyList(),
) {
    val isEmpty: Boolean get() = killMatrix.isEmpty() && advancedStats.isEmpty()
}

@Serializable
data class V3EconomyBucket(
    val rounds: Int? = null,
    val wins: Int? = null,
)

@Serializable
data class V3EconomyRow(
    @SerialName("team_id") val teamId: Int? = null,
    @SerialName("team_tag") val teamTag: String? = null,
    @SerialName("pistol_wins") val pistolWins: Int? = null,
    @SerialName("pistol_win_percent") val pistolWinPercent: Double? = null,
    val eco: V3EconomyBucket = V3EconomyBucket(),
    val low: V3EconomyBucket = V3EconomyBucket(),
    val medium: V3EconomyBucket = V3EconomyBucket(),
    val full: V3EconomyBucket = V3EconomyBucket(),
)

@Serializable
data class V3Game(
    override val id: Int,
    val number: Int,
    @SerialName("map_name") val mapName: String? = null,
    val status: V3GameStatus,
    val duration: String? = null,
    val pick: V3MapPick? = null,
    val score: V3Score = V3Score(),
    @SerialName("side_scores") val sideScores: V3MapSideScores = V3MapSideScores(),
    val players: V3GamePlayers = V3GamePlayers(),
    val rounds: List<V3Round> = emptyList(),
    val url: String? = null,
    val performance: V3Performance = V3Performance(),
    val economy: List<V3EconomyRow> = emptyList(),
) : Identifiable

@Serializable
data class V3GamePerformance(
    @SerialName("game_id") val gameId: Int,
    @SerialName("kill_matrix") val killMatrix: List<V3KillMatrixRow> = emptyList(),
    @SerialName("advanced_stats") val advancedStats: List<V3AdvancedPlayerStats> = emptyList(),
)

@Serializable
data class V3GameEconomy(
    @SerialName("game_id") val gameId: Int,
    val teams: List<V3EconomyRow> = emptyList(),
)

@Serializable
data class V3HeadToHead(
    override val id: Int,
    val url: String,
    @SerialName("event_name") val eventName: String? = null,
    @SerialName("event_series") val eventSeries: String? = null,
    @SerialName("date_text") val dateText: String? = null,
    val teams: List<V3TeamRef> = emptyList(),
    val score: V3Score = V3Score(),
) : Identifiable

@Serializable
data class V3MatchDetail(
    override val id: Int,
    @SerialName("stats_id") val statsId: Int? = null,
    val url: String,
    val status: V3MatchStatus,
    @SerialName("starts_at") val startsAt: Instant? = null,
    @SerialName("date_text") val dateText: String? = null,
    val patch: String? = null,
    val format: String? = null,
    @SerialName("map_vetos") val mapVetos: String? = null,
    val notes: List<String> = emptyList(),
    val event: V3EventRef,
    val teams: List<V3TeamRef> = emptyList(),
    val streams: List<V3Stream> = emptyList(),
    val vods: List<V3Vod> = emptyList(),
    val games: List<V3Game> = emptyList(),
    @SerialName("head_to_head") val headToHead: List<V3HeadToHead> = emptyList(),
    val performance: V3Performance = V3Performance(),
    @SerialName("performance_by_game") val performanceByGame: List<V3GamePerformance> = emptyList(),
    val economy: List<V3EconomyRow> = emptyList(),
    @SerialName("economy_by_game") val economyByGame: List<V3GameEconomy> = emptyList(),
) : Identifiable {
    val firstTeam: V3TeamRef? get() = teams.getOrNull(0)
    val secondTeam: V3TeamRef? get() = teams.getOrNull(1)

    /**
     * Whether scores may be changing: the match is live, or it is scheduled but its start
     * time has passed, so it may have gone live since it was fetched.
     */
    fun mayBeLive(now: Instant): Boolean = when (status) {
        V3MatchStatus.Live -> true
        V3MatchStatus.Scheduled -> startsAt != null && startsAt <= now
        V3MatchStatus.Completed, V3MatchStatus.Unknown -> false
    }
}
