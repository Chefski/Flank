package com.chefski.flank.data.facts

import com.chefski.flank.data.model.V3AdvancedPlayerStats
import com.chefski.flank.data.model.V3Clutches
import com.chefski.flank.data.model.V3Game
import com.chefski.flank.data.model.V3MapPlayerStats
import com.chefski.flank.data.model.V3MultiKills
import com.chefski.flank.data.model.V3PlayerRef
import com.chefski.flank.data.nilIfBlank
import java.util.Locale
import kotlin.math.max

/** One player's numbers, on one map or over every map of the match. */
data class PlayerLine(
    val player: V3PlayerRef,
    val countryCode: String?,
    /** 0 or 1, as in the match. */
    val position: Int,
    /** Most played first. */
    val agents: List<String> = emptyList(),
    val rating: Double? = null,
    val combatScore: Double? = null,
    val kills: Int? = null,
    val deaths: Int? = null,
    val assists: Int? = null,
    val killDeathDifferential: Int? = null,
    val kastPercent: Double? = null,
    val damagePerRound: Double? = null,
    /** Single maps only: an average over maps would need the number of hits on each. */
    val headshotPercent: Double? = null,
    val firstKills: Int? = null,
    val firstDeaths: Int? = null,
    val advanced: V3AdvancedPlayerStats? = null,
    val duels: List<Duel> = emptyList(),
) {
    data class Duel(
        val opponent: V3PlayerRef,
        val kills: Int?,
        val deaths: Int?,
        val differential: Int?,
    )

    val id: String get() = player.identityKey

    /** Two decimals, so 1 reads "1.00" like the rest of the column. */
    fun ratingText(locale: Locale): String? = rating?.let { FlankNumbers.decimal(it, 2, locale) }

    fun combatScoreText(locale: Locale): String? = combatScore?.let { FlankNumbers.decimal(it, 0, locale) }

    /** "29 / 8 / 3" */
    val killsDeathsAssists: String? get() = slashed(kills, deaths, assists)

    val firstKillsDeaths: String? get() = slashed(firstKills, firstDeaths)

    /** "3 × 2K, 1 × 3K" */
    val multiKillsText: String?
        get() = advanced?.multiKills?.let {
            counted(it.two to "2K", it.three to "3K", it.four to "4K", it.five to "5K")
        }

    /** "1 × 1v2" */
    val clutchesText: String?
        get() = advanced?.clutches?.let {
            counted(
                it.oneVsOne to "1v1",
                it.oneVsTwo to "1v2",
                it.oneVsThree to "1v3",
                it.oneVsFour to "1v4",
                it.oneVsFive to "1v5",
            )
        }

    fun accessibilityLabel(locale: Locale): String = listOfNotNull(
        player.name,
        agents.joinToString(", ").nilIfBlank(),
        ratingText(locale)?.let { "rating $it" },
        combatScoreText(locale)?.let { "average combat score $it" },
        kills?.let { "$it kills" },
        deaths?.let { "$it deaths" },
        assists?.let { "$it assists" },
    ).joinToString(", ")

    companion object {
        /** Both teams' players on [game], or over all maps when it is null, best first. */
        fun teams(game: V3Game?, board: MatchBoard): List<List<PlayerLine>> {
            val games = game?.let(::listOf) ?: board.gamesWithStats
            val lines = (0..1).map { team(it, games) }
            val showsRating = showsRating(lines)
            return lines.map { team ->
                team.sortedByDescending { (if (showsRating) it.rating else it.combatScore) ?: -1.0 }
            }
        }

        /** Smaller events have no ratings; the combat score stands in for the whole match. */
        fun showsRating(teams: List<List<PlayerLine>>): Boolean = teams.any { team -> team.any { it.rating != null } }

        /** Who is expected to play, for a match without numbers yet. */
        fun lineups(board: MatchBoard): List<List<PlayerLine>> = (0..1).map { position ->
            board.detail.games.map { players(position, it) }.firstOrNull { it.isNotEmpty() }.orEmpty()
                .map { PlayerLine(it.player, it.countryCode, position) }
        }

        /** "+3", "−3" or "0". */
        fun signed(value: Int): String = when {
            value > 0 -> "+$value"
            value < 0 -> "−${-value}"
            else -> "0"
        }

        /** "79%" for 79. */
        fun percent(value: Double, locale: Locale): String = FlankNumbers.percent(value / 100, locale)

        private fun slashed(vararg values: Int?): String? =
            if (values.all { it == null }) null else values.joinToString(" / ") { it?.toString() ?: "–" }

        private fun counted(vararg values: Pair<Int?, String>): String = values
            .filter { (count, _) -> count != null && count > 0 }
            .joinToString(", ") { (count, name) -> "$count × $name" }
            .ifEmpty { "None" }

        private fun players(position: Int, game: V3Game): List<V3MapPlayerStats> =
            if (position == 0) game.players.team1 else game.players.team2

        private fun team(position: Int, games: List<V3Game>): List<PlayerLine> = games
            .flatMap { game -> players(position, game).map { Appearance(it, game) } }
            .groupBy { it.stats.player.identityKey }
            .map { (_, maps) -> line(maps, position) }

        private class Appearance(val stats: V3MapPlayerStats, val game: V3Game) {
            // Each map counts by its number of rounds, which is how VLR.GG's own "All maps"
            // figures come out.
            val weight = max((game.score.team1 ?: 0) + (game.score.team2 ?: 0), 1).toDouble()
        }

        private fun line(maps: List<Appearance>, position: Int): PlayerLine {
            fun average(value: (V3MapPlayerStats) -> Double?): Double? {
                val known = maps.mapNotNull { map -> value(map.stats)?.let { it * map.weight to map.weight } }
                return if (known.isEmpty()) null else known.sumOf { it.first } / known.sumOf { it.second }
            }
            fun total(value: (V3MapPlayerStats) -> Int?): Int? = sum(maps.map { value(it.stats) })

            val first = maps.first().stats
            val key = first.player.identityKey
            val agents = maps.mapNotNull { it.stats.agent.nilIfBlank() }.groupingBy { it }.eachCount()
            return PlayerLine(
                player = first.player,
                countryCode = first.countryCode,
                position = position,
                agents = agents.entries.sortedByDescending { it.value }.map { it.key },
                rating = average { it.rating },
                combatScore = average { it.averageCombatScore },
                kills = total { it.kills },
                deaths = total { it.deaths },
                assists = total { it.assists },
                killDeathDifferential = total { it.killDeathDifferential },
                kastPercent = average { it.kastPercent },
                damagePerRound = average { it.averageDamagePerRound },
                headshotPercent = first.headshotPercent.takeIf { maps.size == 1 },
                firstKills = total { it.firstKills },
                firstDeaths = total { it.firstDeaths },
                advanced = combined(
                    maps.mapNotNull { map ->
                        map.game.performance.advancedStats.firstOrNull { it.player.identityKey == key }
                    },
                ),
                duels = duels(key, maps.map { it.game }),
            )
        }

        private fun combined(stats: List<V3AdvancedPlayerStats>): V3AdvancedPlayerStats? {
            if (stats.size < 2) return stats.firstOrNull()
            fun total(value: (V3AdvancedPlayerStats) -> Int?): Int? = sum(stats.map(value))
            return V3AdvancedPlayerStats(
                player = stats.first().player,
                teamTag = stats.first().teamTag,
                multiKills = V3MultiKills(
                    two = total { it.multiKills.two },
                    three = total { it.multiKills.three },
                    four = total { it.multiKills.four },
                    five = total { it.multiKills.five },
                ),
                clutches = V3Clutches(
                    oneVsOne = total { it.clutches.oneVsOne },
                    oneVsTwo = total { it.clutches.oneVsTwo },
                    oneVsThree = total { it.clutches.oneVsThree },
                    oneVsFour = total { it.clutches.oneVsFour },
                    oneVsFive = total { it.clutches.oneVsFive },
                ),
                // The economy rating is left out: it can't be added up.
                plants = total { it.plants },
                defuses = total { it.defuses },
            )
        }

        /**
         * The API lists duels from the first team's side only; the second team's are the same
         * ones turned around.
         */
        private fun duels(key: String, games: List<V3Game>): List<Duel> = games
            .flatMap { it.performance.killMatrix }
            .flatMap { row ->
                row.matchups.mapNotNull { matchup ->
                    when (key) {
                        row.player.identityKey ->
                            Duel(matchup.opponent, matchup.kills, matchup.deaths, matchup.differential)
                        matchup.opponent.identityKey ->
                            Duel(row.player, matchup.deaths, matchup.kills, matchup.differential?.let { -it })
                        else -> null
                    }
                }
            }
            .groupBy { it.opponent.identityKey }
            .map { (_, duels) ->
                Duel(
                    opponent = duels.first().opponent,
                    kills = sum(duels.map { it.kills }),
                    deaths = sum(duels.map { it.deaths }),
                    differential = sum(duels.map { it.differential }),
                )
            }
    }
}

/** Null when none of [values] is known. */
internal fun sum(values: List<Int?>): Int? = values.filterNotNull().takeIf { it.isNotEmpty() }?.sum()
