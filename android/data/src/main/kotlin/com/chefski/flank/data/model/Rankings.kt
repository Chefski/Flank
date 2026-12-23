package com.chefski.flank.data.model

import com.chefski.flank.data.facts.ProfilePicture
import com.chefski.flank.data.folded
import com.chefski.flank.data.nilIfBlank
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class RankingsDataModel(
    val status: Int,
    val segments: List<Rankings>,
)

/** A ranked team. */
@Serializable
data class Rankings(
    val rank: String,
    val team: String,
    /** VLR.GG team id, from API builds that send it. Older payloads omit it. */
    @SerialName("team_id") val teamId: Int? = null,
    val country: String,
    @SerialName("last_played") val lastPlayed: String = "",
    @SerialName("last_played_team") val lastPlayedTeam: String = "",
    @SerialName("last_played_team_logo") val lastPlayedTeamLogo: String = "",
    val record: String,
    val earnings: String = "",
    val logo: String = "",
    @SerialName("logo_light") val logoLight: String? = null,
    @SerialName("logo_dark") val logoDark: String? = null,
) {
    /** Stays the same when a refresh changes a team's record or place. */
    val rowId: String get() = teamId?.toString() ?: "$team|$country"

    /** Without VLR.GG's generic logo. */
    val image: V3Image
        get() = V3Image(
            url = ProfilePicture.real(logo),
            lightUrl = ProfilePicture.real(logoLight),
            darkUrl = ProfilePicture.real(logoDark),
        )

    val accessibilitySummary: String get() = "Rank $rank, $team, record $record"

    /** Whether the team is called something with [query] in it, whatever its case and accents. */
    fun mentions(query: String): Boolean = query.trim().folded() in team.folded()
}

@Serializable
data class StatsDataModel(
    val status: Int,
    val segments: List<PlayerStats>,
)

@Serializable
data class PlayerStats(
    val player: String,
    @SerialName("player_id") val playerId: String? = null,
    @SerialName("player_url") val playerUrl: String? = null,
    val org: String,
    val agents: List<String> = emptyList(),
    @SerialName("rounds_played") val roundsPlayed: String,
    val rating: String,
    @SerialName("average_combat_score") val averageCombatScore: String,
    @SerialName("kill_deaths") val killDeaths: String,
    @SerialName("kill_assists_survived_traded") val killAssistsSurvivedTraded: String,
    @SerialName("average_damage_per_round") val averageDamagePerRound: String,
    @SerialName("kills_per_round") val killsPerRound: String,
    @SerialName("assists_per_round") val assistsPerRound: String,
    @SerialName("first_kills_per_round") val firstKillsPerRound: String,
    @SerialName("first_deaths_per_round") val firstDeathsPerRound: String,
    @SerialName("headshot_percentage") val headshotPercentage: String,
    @SerialName("clutch_success_percentage") val clutchSuccessPercentage: String,
) : Identifiable {
    override val id: String get() = playerId ?: playerUrl ?: "$player|$org"

    /** VLR.GG writes "N/A" for players without a team. */
    val team: String? get() = org.nilIfBlank()?.takeUnless { it.equals("N/A", ignoreCase = true) }

    /** The player's page in the app, when they have one. */
    val numericId: Int? get() = playerId?.toIntOrNull()

    /** Everything a stats card shows, with the abbreviations spelled out for TalkBack. */
    val accessibilitySummary: String
        get() {
            val metrics = listOf(
                "rating" to rating,
                "kill death ratio" to killDeaths,
                "average combat score" to averageCombatScore,
                "average damage per round" to averageDamagePerRound,
                "headshots" to headshotPercentage,
                "clutch success" to clutchSuccessPercentage,
                "kills per round" to killsPerRound,
            ).map { (name, value) -> "$name ${value.nilIfBlank() ?: "unavailable"}" }
            return (listOfNotNull(player.nilIfBlank(), org.nilIfBlank()) + metrics).joinToString(", ")
        }
}
