package com.chefski.flank.data.facts

import com.chefski.flank.data.isSameName
import com.chefski.flank.data.model.V3EconomyRow
import com.chefski.flank.data.model.V3Game
import com.chefski.flank.data.model.V3GameStatus
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.data.nilIfBlank

/**
 * What the match page works out from a match before showing it: which map is on, who won each,
 * whose pick it was, and which maps have something to show.
 */
data class MatchBoard(val detail: V3MatchDetail) {
    // Teams

    fun team(position: Int): V3TeamRef? = detail.teams.getOrNull(position)

    fun name(position: Int): String = team(position)?.name.nilIfBlank() ?: "TBD"

    /**
     * The team's tag ("JL"), or its name. The API rarely sends team tags, so the players' tags
     * fill in.
     */
    fun shortName(position: Int): String = tag(position) ?: name(position)

    fun tag(position: Int): String? = team(position)?.tag.nilIfBlank()
        ?: detail.games.firstNotNullOfOrNull { game ->
            val players = if (position == 0) game.players.team1 else game.players.team2
            players.firstNotNullOfOrNull { it.teamTag.nilIfBlank() }
        }

    /** Which team a tag in the veto line means. */
    fun position(tag: String?): Int? {
        if (tag == null) return null
        return (0..1).firstOrNull { tag(it).equals(tag, ignoreCase = true) }
            // Fall back to a team whose name starts with the tag ("MIR" → "MIR Gaming").
            ?: (0..1).firstOrNull { team(it)?.name?.startsWith(tag, ignoreCase = true) == true }
    }

    // Maps

    enum class MapState {
        Live,

        /**
         * The series is on and this map comes next, or has only just started. The data can't
         * tell warm-up from play, so it never claims more than that.
         */
        UpNext,
        Unplayed,
        Played,
    }

    fun state(game: V3Game): MapState = when {
        game.id == liveGameId -> MapState.Live
        game.status == V3GameStatus.Completed || game.status == V3GameStatus.InProgress || game.hasStarted ->
            MapState.Played
        game.id == upNextGameId -> MapState.UpNext
        else -> MapState.Unplayed
    }

    /**
     * The map being played right now: the one the API marks in progress, or, while the match is
     * live, the first unfinished map that already has rounds or a score.
     */
    val liveGameId: Int? =
        if (detail.status != V3MatchStatus.Live) {
            null
        } else {
            val game = detail.games.firstOrNull { it.status == V3GameStatus.InProgress }
                ?: detail.games.firstOrNull { it.status != V3GameStatus.Completed && it.hasStarted }
            game?.id
        }

    private val upNextGameId: Int? =
        if (detail.status != V3MatchStatus.Live || liveGameId != null) {
            null
        } else {
            detail.games.firstOrNull { it.status != V3GameStatus.Completed }?.id
        }

    private val V3Game.hasStarted: Boolean
        get() = rounds.isNotEmpty() || (score.team1 ?: 0) + (score.team2 ?: 0) > 0

    /**
     * Maps worth a row. Before the veto every map is "TBD", and three of those say less than
     * "Best of 3" already does.
     */
    val listedGames: List<V3Game>
        get() = detail.games.filter { mapName(it) != null || state(it) != MapState.Unplayed }

    fun mapName(game: V3Game): String? = game.mapName.nilIfBlank()?.takeUnless { it.equals("TBD", ignoreCase = true) }

    fun mapTitle(game: V3Game): String = mapName(game) ?: "Map ${game.number}"

    /** 0 or 1 once a finished map has a higher score on one side. */
    fun winner(game: V3Game): Int? {
        val (first, second) = game.score
        if (game.status != V3GameStatus.Completed || first == null || second == null || first == second) return null
        return if (first > second) 0 else 1
    }

    /**
     * The map left over after the veto. Only said with evidence: the veto names it ("Lotus
     * remains"), or, without a veto, it's the last map of a best-of series (map 3 of a Bo3). A
     * partial map list ending early is not enough.
     */
    fun isDecider(game: V3Game): Boolean {
        if (game.pick?.team != null) return false
        val remaining = veto?.lastOrNull { it.action == MapVetoStep.Action.Remains }?.map
        if (remaining != null) return mapName(game)?.isSameName(remaining) ?: false
        // Only odd series have a decider: a Bo2 is two picks and can end 1–1.
        val bestOf = bestOf(detail.format) ?: return false
        return bestOf > 1 && bestOf % 2 != 0 && game.number == bestOf
    }

    val veto: List<MapVetoStep>? = detail.mapVetos?.let(MapVetoStep::parse)

    /** Whether a map has a replay to open. */
    fun canReplay(game: V3Game): Boolean = game.status == V3GameStatus.Completed ||
        game.status == V3GameStatus.InProgress || state(game) == MapState.Live

    /**
     * The live map counts as in progress even when the API didn't mark it so; otherwise its
     * partial replay would be saved as final.
     */
    fun isInProgress(game: V3Game): Boolean = game.status == V3GameStatus.InProgress || game.id == liveGameId

    // Sections

    val gamesWithRounds: List<V3Game> get() = detail.games.filter { it.rounds.isNotEmpty() }

    val gamesWithEconomy: List<V3Game> get() = detail.games.filter { it.economy.isNotEmpty() }

    /**
     * Maps with numbers for at least one player. Maps still to come list the players with
     * nothing next to their names.
     */
    val gamesWithStats: List<V3Game>
        get() = detail.games.filter { game ->
            !game.performance.isEmpty || (game.players.team1 + game.players.team2).any {
                it.rating != null || it.averageCombatScore != null || it.kills != null
            }
        }

    val hasLineups: Boolean
        get() = detail.games.any { it.players.team1.isNotEmpty() || it.players.team2.isNotEmpty() }

    enum class Section(val title: String) {
        Overview("Overview"),
        Players("Players"),
        Rounds("Rounds"),
        Economy("Economy"),
        History("History"),
    }

    /** The tabs with something in them. */
    val sections: List<Section>
        get() = Section.entries.filter { section ->
            when (section) {
                Section.Overview -> true
                Section.Players -> hasLineups || gamesWithStats.isNotEmpty()
                Section.Rounds -> gamesWithRounds.isNotEmpty()
                Section.Economy -> detail.economy.isNotEmpty() || gamesWithEconomy.isNotEmpty()
                Section.History -> detail.headToHead.isNotEmpty()
            }
        }

    /**
     * A team's row, found by its id, or else by its place in the table. A row that is known to
     * be the other team's never stands in for a missing one.
     */
    fun economyRow(position: Int, table: List<V3EconomyRow>): V3EconomyRow? {
        fun V3EconomyRow.isOf(position: Int) = teamId != null && teamId == team(position)?.id
        return table.firstOrNull { it.isOf(position) }
            ?: table.getOrNull(position)?.takeUnless { it.isOf(1 - position) }
    }

    companion object {
        /** 3 for "Bo3" or "Best of 3"; null when the format doesn't say. */
        fun bestOf(format: String?): Int? {
            val text = format?.lowercase() ?: return null
            if (!text.startsWith("bo") && !text.startsWith("best of")) return null
            return text.filter { it.isDigit() }.toIntOrNull()
        }
    }
}

/** One step of the map veto line, e.g. "JL ban Bind" or "Lotus remains". */
data class MapVetoStep(
    val action: Action,
    val teamTag: String?,
    val map: String,
) {
    enum class Action { Ban, Pick, Remains }

    companion object {
        private val space = Regex(" +")

        /**
         * Parses "JL ban Bind; MIR ban Summit; JL pick Corrode; …; Lotus remains". Returns null
         * when any step isn't in that shape, so the raw text shows instead.
         */
        fun parse(text: String): List<MapVetoStep>? {
            val parts = text.split(';').mapNotNull { it.nilIfBlank() }
            if (parts.isEmpty()) return null
            return parts.map { step(it) ?: return null }
        }

        private fun step(text: String): MapVetoStep? {
            val words = text.split(space)
            if (words.size >= 2 && words.last().equals("remains", ignoreCase = true)) {
                return MapVetoStep(Action.Remains, null, words.dropLast(1).joinToString(" "))
            }
            val index = words.indexOfFirst { it.lowercase() in setOf("ban", "pick") }
            if (index <= 0 || index >= words.size - 1) return null
            return MapVetoStep(
                action = if (words[index].equals("ban", ignoreCase = true)) Action.Ban else Action.Pick,
                teamTag = words.take(index).joinToString(" "),
                map = words.drop(index + 1).joinToString(" "),
            )
        }
    }
}
