package com.chefski.flank.data.facts

import com.chefski.flank.data.capitalizedWords
import com.chefski.flank.data.isSameName
import com.chefski.flank.data.model.V3EconomyBucket
import com.chefski.flank.data.model.V3EconomyRow
import com.chefski.flank.data.model.V3Game
import com.chefski.flank.data.model.V3HeadToHead
import com.chefski.flank.data.model.V3Round
import com.chefski.flank.data.model.V3Side
import com.chefski.flank.data.model.V3Stream
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.data.model.V3Vod
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.parseApiDay
import java.util.Locale
import kotlin.math.max

/**
 * How a round was won, from the API's `method_code` (or its `method` text), or from the replay's
 * words for it ("Spike defused").
 */
data class RoundWinMethod(val kind: Kind, val title: String) {
    enum class Kind { Elimination, Defuse, Detonation, Time, Other }

    companion object {
        fun of(round: V3Round): RoundWinMethod? = of(round.methodCode ?: round.method)

        fun of(text: String?): RoundWinMethod? {
            val raw = text.nilIfBlank()?.lowercase()?.replace(' ', '_') ?: return null
            return when (raw) {
                "elim", "elimination", "eliminated" -> RoundWinMethod(Kind.Elimination, "Elimination")
                "defuse", "spike_defused", "defused" -> RoundWinMethod(Kind.Defuse, "Spike defused")
                "boom", "spike_exploded", "spike_detonated", "detonate", "detonated", "exploded" ->
                    RoundWinMethod(Kind.Detonation, "Spike detonated")
                "time", "time_expired", "timeout" -> RoundWinMethod(Kind.Time, "Time ran out")
                else -> RoundWinMethod(Kind.Other, raw.replaceFirstChar { it.titlecase() }.replace('_', ' '))
            }
        }
    }
}

/** Rounds 1–12, 13–24, then overtime in rows of 12. */
data class RoundHalf(val index: Int, val title: String, val rounds: List<V3Round>) {
    companion object {
        const val ROUNDS_PER_ROW = 12

        fun of(game: V3Game): List<RoundHalf> = game.rounds.sortedBy { it.number }
            .groupBy { max(0, it.number - 1) / ROUNDS_PER_ROW }
            .toSortedMap()
            .map { (index, rounds) ->
                val title = when (index) {
                    0 -> "First half"
                    1 -> "Second half"
                    else -> "Overtime"
                }
                RoundHalf(index, title, rounds)
            }
    }
}

/** "Sentinels won on attack". */
fun MatchBoard.outcome(round: V3Round): String {
    val name = name(round.winner.position ?: return "Winner unknown")
    return when (round.side) {
        V3Side.Attack -> "$name won on attack"
        V3Side.Defense -> "$name won on defence"
        V3Side.Unknown -> "$name won"
    }
}

fun MatchBoard.accessibilityLabel(round: V3Round): String {
    val (first, second) = round.scoreAfter
    return listOfNotNull(
        "Round ${round.number}",
        outcome(round),
        RoundWinMethod.of(round)?.title,
        if (first != null && second != null) "score $first to $second" else null,
    ).joinToString(", ")
}

/** For every kind of buy, how many of those rounds each team won. */
data class BuyKind(val id: String, val title: String, val sides: List<Side>) {
    data class Side(val rounds: Int?, val wins: Int?) {
        /** From 0 to 1. */
        val share: Float get() = if (rounds == null) 0f else (wins ?: 0).toFloat() / max(rounds, 1)

        /** "17 of 29". */
        val text: String
            get() = when {
                rounds == null -> wins?.let { "$it won" } ?: "Unknown"
                rounds <= 0 -> "None"
                else -> "${wins ?: 0} of $rounds"
            }
    }

    companion object {
        /**
         * The kinds of buys there were, on one map or on all of them.
         *
         * The match's own totals are only the first map's, so all maps are added up here and the
         * totals used just when there is nothing per map.
         */
        fun of(board: MatchBoard, gameId: Int?): List<BuyKind> {
            val games = board.gamesWithEconomy
            val tables = if (games.isEmpty()) {
                listOf(board.detail.economy)
            } else {
                games.filter { gameId == null || it.id == gameId }.map { it.economy }
            }
            return of((0..1).map { position -> tables.mapNotNull { board.economyRow(position, it) } })
        }

        /** @param teams Each team's rows, one per map. */
        private fun of(teams: List<List<V3EconomyRow>>): List<BuyKind> {
            fun kind(id: String, title: String, bucket: (V3EconomyRow) -> V3EconomyBucket) =
                BuyKind(id, title, teams.map { rows ->
                    Side(rounds = sum(rows.map { bucket(it).rounds }), wins = sum(rows.map { bucket(it).wins }))
                })
            // Somebody wins every pistol round, so together the teams' wins are all of them.
            val pistols = teams.map { rows -> sum(rows.map { it.pistolWins }) }
            val played = if (pistols.all { it != null }) sum(pistols) else null
            return listOf(
                BuyKind("pistol", "Pistol rounds", pistols.map { Side(played, it) }),
                kind("full", "Full buys") { it.full },
                kind("medium", "Medium buys") { it.medium },
                kind("low", "Low buys") { it.low },
                kind("eco", "Eco rounds") { it.eco },
            ).filter { kind -> kind.sides.any { (it.rounds ?: 0) > 0 || (it.wins ?: 0) > 0 } }
        }
    }
}

/** An earlier match between the two teams. */
data class MatchMeeting(
    val match: V3HeadToHead,
    /**
     * Scores in this match's team order. Null when the two teams can't be told apart, which is
     * the case for the entries of a match whose opponent isn't known yet.
     */
    val score: Score?,
) {
    data class Score(val first: Int?, val second: Int?)

    /** 0 or 1, in this match's team order. */
    val winner: Int?
        get() {
            val (first, second) = score ?: return null
            return if (first == null || second == null || first == second) null else if (first > second) 0 else 1
        }

    /** "1 Jul 2026" for VLR.GG's "2026/07/01". */
    fun date(locale: Locale): String? =
        match.dateText.nilIfBlank()?.let { text -> parseApiDay(text)?.let { FlankDates.shortFullDay(it, locale) } ?: text }

    companion object {
        fun of(board: MatchBoard): List<MatchMeeting> = board.detail.headToHead.map { of(it, board) }

        /** Whether there is a tally to show: every score can be read from this match's side. */
        fun areComparable(meetings: List<MatchMeeting>): Boolean =
            meetings.isNotEmpty() && meetings.all { it.score != null }

        private fun of(match: V3HeadToHead, board: MatchBoard): MatchMeeting {
            val first = position(match.teams.getOrNull(0), board)
            val second = position(match.teams.getOrNull(1), board)
            // One team can go by an old name; with both sides of this match known, the other one
            // still settles who is who.
            val areKnown = (0..1).none { isUndecidedTeam(board.team(it)?.name) }
            val isFlipped = when (first to second) {
                0 to 1 -> false
                1 to 0 -> true
                0 to null, null to 1 -> if (areKnown) false else null
                1 to null, null to 0 -> if (areKnown) true else null
                else -> null
            } ?: return MatchMeeting(match, null)
            val (one, two) = match.score
            return MatchMeeting(match, if (isFlipped) Score(two, one) else Score(one, two))
        }

        private fun position(team: V3TeamRef?, board: MatchBoard): Int? = (0..1).firstOrNull { position ->
            val candidate = board.team(position)
            when {
                team == null || isUndecidedTeam(candidate?.name) || isUndecidedTeam(team.name) -> false
                team.id != null && candidate?.id != null -> team.id == candidate.id
                else -> team.name.isSameName(candidate?.name)
            }
        }
    }
}

enum class StreamProvider(val title: String) {
    Twitch("Twitch"),
    YouTube("YouTube"),
    Other("Other streams"),
    ;

    companion object {
        fun of(platform: String?): StreamProvider {
            val name = platform?.trim()?.lowercase().orEmpty()
            return when {
                "twitch" in name -> Twitch
                "youtube" in name || name == "yt" -> YouTube
                else -> Other
            }
        }

        /** The streams by site, leaving out sites without any. */
        fun groups(streams: List<V3Stream>): List<Pair<StreamProvider, List<V3Stream>>> =
            streams.groupBy { of(it.platform) }.toSortedMap().toList()
    }
}

/** "YouTube · Map 1". */
val V3Vod.description: String?
    get() = listOfNotNull(
        platform.nilIfBlank()?.capitalizedWords()?.replace("Youtube", "YouTube"),
        mapNumber?.let { "Map $it" },
    ).joinToString(" · ").nilIfBlank()

/**
 * The language is what people pick a stream by; the country is the closest we have. The site is
 * only spelled out when its logo isn't there to say it.
 */
fun V3Stream.description(locale: Locale): String? {
    val country = countryName(countryCode, locale)?.let { listOfNotNull(countryFlag(countryCode), it).joinToString(" ") }
    val site = platform.nilIfBlank()
        ?.takeIf { StreamProvider.of(it) == StreamProvider.Other && !it.equals("other", ignoreCase = true) }
        ?.capitalizedWords()
    return listOfNotNull(country, site).joinToString(" · ").nilIfBlank()
}
