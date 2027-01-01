package com.chefski.flank.data.facts

import com.chefski.flank.data.capitalizedWords
import com.chefski.flank.data.folded
import com.chefski.flank.data.model.EventsSegment
import com.chefski.flank.data.model.V3EventBracket
import com.chefski.flank.data.model.V3EventDetail
import com.chefski.flank.data.model.V3EventGroup
import com.chefski.flank.data.model.V3EventGroupTeam
import com.chefski.flank.data.model.V3EventGroupTeamState
import com.chefski.flank.data.model.V3EventMatch
import com.chefski.flank.data.model.V3EventPlayerStats
import com.chefski.flank.data.model.V3EventPrize
import com.chefski.flank.data.model.V3EventStandingTable
import com.chefski.flank.data.model.V3EventStatus
import com.chefski.flank.data.model.V3EventSummary
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.store.EventListState
import com.chefski.flank.data.store.ListLoadState
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

// The list

/** The live feed can supply ongoing events missing from the upcoming list. */
fun emptyEventsState(segment: EventsSegment, list: ListLoadState, live: ListLoadState): ListLoadState =
    when {
        segment != EventsSegment.Ongoing || list.isFirstLoad || list.isFailed -> list
        live.isFirstLoad || live.isFailed -> live
        else -> list
    }

/**
 * The events of one segment, those with a live match first.
 *
 * @param list The state of the segment's own list: the upcoming one for Ongoing and Upcoming.
 */
fun eventsIn(segment: EventsSegment, list: EventListState, live: EventListState): List<V3EventSummary> {
    val liveIds = live.events.mapTo(HashSet()) { it.id }
    return when (segment) {
        EventsSegment.Ongoing -> {
            val ongoing = list.events.filter { it.status == V3EventStatus.Ongoing || it.id in liveIds }
            val listed = ongoing.mapTo(HashSet()) { it.id }
            // A live event missing from the upcoming list still belongs here. Wait only while the
            // upcoming list has nothing to show yet, so a saved or failed list (offline) doesn't
            // hide live events.
            val isSettled = list.hasLoaded || list.events.isNotEmpty() || list.loadState.isFailed
            val unlisted = if (isSettled) live.events.filter { it.id !in listed } else emptyList()
            val (withMatch, others) = ongoing.partition { it.id in liveIds }
            withMatch + unlisted + others
        }
        EventsSegment.Upcoming -> list.events.filter { it.status != V3EventStatus.Ongoing && it.id !in liveIds }
        EventsSegment.Completed -> list.events
    }
}

/** When it runs and which scene it belongs to, "Dec 5–27  🇰🇷". */
val V3EventSummary.subtitle: String?
    get() = listOfNotNull(eventDates(dateText), eventRegionFlag(regionCode)).joinToString("  ").nilIfBlank()

fun V3EventSummary.accessibilityLabel(isLive: Boolean, locale: Locale): String = listOfNotNull(
    name,
    if (isLive) "Live" else "Ongoing".takeIf { status == V3EventStatus.Ongoing },
    dateText.nilIfBlank(),
    prize.displayText?.let { "Prize pool $it" },
    regionCode.nilIfBlank()?.let { if (isInternationalRegion(it)) "International" else countryName(it, locale) },
).joinToString(", ")

/** Prize pools in other currencies come with a conversion, "300,000 TRY ~ $5,920". */
object EventPrizePool {
    /** The dollars, which every event has in common and the events list shows too. */
    fun short(text: String): String = text.split('~').last().nilIfBlank() ?: text

    fun hasConversion(text: String): Boolean = '~' in text
}

// The page

/** "Sep 12 – Oct 6, 2025 · Accor Arena, Paris 🇫🇷". */
val V3EventDetail.whenAndWhere: String?
    get() {
        // The space doesn't break, or the flag could end up alone on the next line.
        val place = location.nilIfBlank()?.let { listOfNotNull(it, eventRegionFlag(regionCode)).joinToString("\u00A0") }
        val money = prize.displayText
        // One lone tile would shout; a single fact fits in the sentence.
        val fact = when {
            money != null && teams.isEmpty() -> EventPrizePool.short(money)
            money == null && teams.isNotEmpty() -> "${teams.size} teams"
            else -> null
        }
        return listOfNotNull(dateText.nilIfBlank(), place, fact).joinToString(" · ").nilIfBlank()
    }

/** VLR.GG lists the teams of one stage, which is not everybody once some are out. */
val V3EventDetail.teamsLabel: String
    get() = activeStage?.name.nilIfBlank()?.takeIf { stages.size > 1 }?.let { "Teams in $it" } ?: "Teams"

/** Matches that are on, then the soonest scheduled ones. */
data class EventMatches(val live: List<V3Match>, val next: List<V3Match>) {
    val title: String
        get() = when {
            live.isEmpty() -> "Next up"
            next.isEmpty() -> "Live now"
            else -> "Now and next"
        }

    companion object {
        private const val NEXT_UP_LIMIT = 2

        fun of(matches: List<V3Match>, zone: ZoneId = ZoneId.systemDefault()): EventMatches = EventMatches(
            live = matches.filter { it.status == V3MatchStatus.Live },
            // Ones without a start time keep VLR.GG's order, last.
            next = matches.filter { it.status.isAhead }
                .sortedWith(compareBy(nullsLast()) { it.scheduledAt(zone) })
                .take(NEXT_UP_LIMIT),
        )

        /** Whether results are worth a tab of their own: only while something is still to be played. */
        fun hasTabs(matches: List<V3Match>): Boolean {
            val results = matches.count { it.status == V3MatchStatus.Completed }
            return results in 1..<matches.size
        }

        fun upcoming(matches: List<V3Match>): List<V3Match> = matches.filter { it.status.isAhead }

        /** Listed oldest first by VLR.GG; the latest results matter most. */
        fun results(matches: List<V3Match>): List<V3Match> =
            matches.filter { it.status == V3MatchStatus.Completed }.asReversed()

        /**
         * The round leads the grey line, as it is what tells these matches apart. The stage
         * follows only when the event has more than one.
         */
        fun note(match: V3Match, hasStages: Boolean): String? = listOfNotNull(
            match.event.series.nilIfBlank(),
            match.event.stage.nilIfBlank()?.takeIf { hasStages },
        ).joinToString(" · ").nilIfBlank()

        fun hasStages(matches: List<V3Match>): Boolean = matches.distinctBy { it.event.stage }.size > 1

        private val V3MatchStatus.isAhead: Boolean
            get() = this == V3MatchStatus.Scheduled || this == V3MatchStatus.Unknown
    }
}

/**
 * Who came where, for the places that say something: an amount, a team, or both.
 *
 * @property winner The team in first place, when the list opens with exactly one.
 */
data class EventPlacements(val all: List<V3EventPrize>, val hidesTeams: Boolean) {
    val winner: V3EventPrize?
        get() = all.firstOrNull()?.takeIf { first ->
            first.team != null && first.placement == "1st" && all.count { it.placement == first.placement } == 1
        }

    companion object {
        fun of(detail: V3EventDetail, hidesTeams: Boolean): EventPlacements {
            val known = detail.prizes.filter { it.team != null || it.prize.displayText != null }
            return EventPlacements(if (hidesTeams) known.map { it.withoutTeam } else known, hidesTeams)
        }
    }
}

// Standings

/** One team's line in a group or season table: a headline number, and the rest for later. */
data class EventStanding(
    val rank: String?,
    val name: String,
    val team: V3TeamRef?,
    val state: V3EventGroupTeamState,
    /** The number in the table's one column. */
    val value: String,
    val facts: List<Fact>,
    val accessibilityLabel: String,
) {
    data class Fact(val label: String, val value: String)
}

/** A group or season table, whichever way the API described it. */
data class EventStandings(
    val title: String,
    /** What the one column of numbers is, "W–L". */
    val valueTitle: String,
    val rows: List<EventStanding>,
) {
    companion object {
        /**
         * Round-robin stages come twice, as a group and as a plain table. The group knows more,
         * so the table only fills in the columns the group doesn't have.
         */
        fun tables(detail: V3EventDetail): List<EventStandings> {
            val tables = detail.standings.filter { it.rows.isNotEmpty() }.toMutableList()
            val groups = detail.groups.filter { it.teams.isNotEmpty() }.map { group ->
                val twin = tables.firstOrNull { isSame(it, group) }?.also { tables.remove(it) }
                of(group, twin)
            }
            val known = detail.groups.flatMap { it.teams }.map { it.team } +
                detail.teams.map { it.team } +
                detail.prizes.mapNotNull { it.team }
            return groups + tables.map { of(it, known) }
        }

        private fun isSame(table: V3EventStandingTable, group: V3EventGroup): Boolean {
            val names = table.rows.mapNotNullTo(HashSet()) { key(cell(it, nameColumn(table))) }
            return names.isNotEmpty() && names == group.teams.mapNotNullTo(HashSet()) { key(it.team.name) }
        }

        // From a group

        private fun of(group: V3EventGroup, twin: V3EventStandingTable?): EventStandings {
            // Hidden when no row has a series record, e.g. against an API that couldn't read it.
            val showsSeries = group.teams.any { it.standing.series != null }
            return EventStandings(
                title = group.displayName ?: "Standings",
                valueTitle = if (showsSeries) "W–L" else "Maps",
                rows = group.teams.map { row ->
                    val standing = row.standing
                    EventStanding(
                        rank = "${row.rank}",
                        name = row.team.name,
                        team = row.team,
                        state = row.state,
                        value = (if (showsSeries) standing.series else standing.maps)?.let(::text) ?: "–",
                        facts = facts(row, twin),
                        accessibilityLabel = accessibilityLabel(row),
                    )
                },
            )
        }

        private fun facts(row: V3EventGroupTeam, twin: V3EventStandingTable?): List<EventStanding.Fact> = buildList {
            fun add(label: String, value: String?) {
                if (value != null) add(EventStanding.Fact(label, value))
            }
            val standing = row.standing
            add("Status", stateName(row.state))
            add("Matches", standing.series?.let(::text))
            add("Maps", standing.maps?.let(::text))
            if (!row.isShiftedLegacyRow && row.roundsWon != null && row.roundsLost != null) {
                add("Rounds", "${row.roundsWon}–${row.roundsLost}")
            }
            add("Round difference", standing.roundDifferential?.let(::signed))
            if (twin == null) return@buildList
            val cells = twin.rows.firstOrNull { key(cell(it, nameColumn(twin))) == key(row.team.name) }
                ?: return@buildList
            twin.columns.forEachIndexed { index, column ->
                if (column.lowercase() !in groupColumns) add(if (column == "T") "Ties" else column, cell(cells, index))
            }
        }

        /** Table columns that repeat what a group row already says. */
        private val groupColumns = setOf("team", "w", "l", "rec", "map", "rnd", "δ", "#")

        private fun stateName(state: V3EventGroupTeamState): String? = when (state) {
            V3EventGroupTeamState.Advanced -> "Advanced"
            V3EventGroupTeamState.Eliminated -> "Eliminated"
            V3EventGroupTeamState.Active, V3EventGroupTeamState.Unknown -> null
        }

        private fun accessibilityLabel(row: V3EventGroupTeam): String {
            val standing = row.standing
            return listOfNotNull(
                "${row.rank}",
                row.team.name,
                standing.series?.let { "${it.won} wins, ${it.lost} losses" },
                standing.maps?.let { "maps ${it.won} to ${it.lost}" },
                standing.roundDifferential?.let { "round difference ${signed(it)}" },
                stateName(row.state)?.lowercase(),
            ).joinToString(", ")
        }

        // From a plain table

        /**
         * The columns are whatever VLR.GG printed, so the headline is points when there are any,
         * then wins and losses, then the last column.
         */
        private fun of(table: V3EventStandingTable, known: List<V3TeamRef>): EventStandings {
            val columns = table.columns.map { it.lowercase() }
            fun index(vararg names: String) = columns.indexOfFirst { it in names }.takeIf { it >= 0 }
            val name = nameColumn(table)
            val points = index("pts", "points", "pt")
            val wins = index("w")
            val losses = index("l")
            val last = columns.indices.lastOrNull { it != name }
            val rank = index("#")

            return EventStandings(
                title = table.stage.nilIfBlank() ?: "Standings",
                valueTitle = when {
                    points != null -> table.columns[points]
                    wins != null && losses != null -> "W–L"
                    else -> last?.let(table.columns::get).orEmpty()
                },
                rows = table.rows.map { row ->
                    val team = cell(row, name) ?: "–"
                    val value = when {
                        points != null -> cell(row, points)
                        wins != null && losses != null -> "${cell(row, wins) ?: "–"}–${cell(row, losses) ?: "–"}"
                        else -> last?.let { cell(row, it) }
                    }
                    val facts = table.columns.mapIndexedNotNull { index, column ->
                        if (index == name) null else EventStanding.Fact(column, cell(row, index) ?: "–")
                    }
                    EventStanding(
                        rank = rank?.let { cell(row, it) },
                        name = team,
                        team = known.firstOrNull { key(it.name) == key(team) },
                        state = V3EventGroupTeamState.Unknown,
                        value = value ?: "–",
                        facts = facts,
                        accessibilityLabel = (listOf(team) + facts.map { "${it.label} ${it.value}" }).joinToString(", "),
                    )
                },
            )
        }

        private fun nameColumn(table: V3EventStandingTable): Int =
            table.columns.indexOfFirst { it.equals("team", ignoreCase = true) }.coerceAtLeast(0)

        private fun cell(row: List<String?>, index: Int): String? = row.getOrNull(index).nilIfBlank()

        private fun key(name: String?): String? = name.nilIfBlank()?.folded()

        private fun text(record: V3EventGroupTeam.Record): String = "${record.won}–${record.lost}"

        private fun signed(value: Int): String = if (value > 0) "+$value" else "$value"
    }
}

// Brackets

/**
 * Brackets that are played in the same rounds, such as the four little brackets of a group
 * stage. They share one round picker.
 */
data class EventBracketBlock(
    val id: Int,
    val roundTitles: List<String>,
    val brackets: List<Bracket>,
    /** Whether the stage has other brackets, so that each needs its number. */
    val isNumbered: Boolean,
) {
    data class Round(val title: String, val matches: List<V3EventMatch>)

    /** An upper bracket together with the lower one its losers drop into. */
    data class Bracket(
        /** Counts all brackets of the stage; the API doesn't name them. */
        val number: Int,
        val rounds: List<Round>,
    )

    val title: String
        get() = when {
            brackets.size > 1 -> "Brackets"
            isNumbered && brackets.isNotEmpty() -> "Bracket ${brackets.first().number}"
            else -> "Bracket"
        }

    /** The round to open on: the one the event has got to, or the last once it is over. */
    val currentRound: Int
        get() {
            var next: Pair<Int, Instant?>? = null
            for (index in roundTitles.indices) {
                for (match in brackets.flatMap { it.rounds[index].matches }) {
                    if (match.isDecided) continue
                    val soonest = next?.second
                    if (next == null) {
                        next = index to match.startsAt
                    } else if (match.startsAt != null && (soonest == null || match.startsAt < soonest)) {
                        next = index to match.startsAt
                    }
                }
            }
            return next?.first ?: (roundTitles.size - 1).coerceAtLeast(0)
        }

    companion object {
        fun blocks(brackets: List<V3EventBracket>): List<EventBracketBlock> {
            val units = mutableListOf<MutableList<V3EventBracket>>()
            for (bracket in brackets) {
                if (bracket.rounds.all { it.matches.isEmpty() }) continue
                val type = bracket.type.lowercase()
                val last = units.lastOrNull()
                val startsNew = type in setOf("upper", "main", "") ||
                    last == null || last.any { it.type.lowercase() == type }
                if (startsNew) units += mutableListOf(bracket) else last.add(bracket)
            }

            return units.mapIndexed { index, unit -> Bracket(index + 1, rounds(unit)) }
                .groupBy { bracket -> bracket.rounds.map { it.title } }
                .map { (titles, brackets) ->
                    EventBracketBlock(
                        id = brackets.first().number - 1,
                        roundTitles = titles,
                        brackets = brackets,
                        isNumbered = units.size > 1,
                    )
                }
        }

        /**
         * Every round in the order it is reached: the grand final hangs off the upper bracket in
         * the data, but is played after the lower one.
         */
        private fun rounds(unit: List<V3EventBracket>): List<Round> {
            val all = unit.flatMap { bracket ->
                bracket.rounds.filter { it.matches.isNotEmpty() }.map { bracket.type to it }
            }
            val names = all.groupingBy { (_, round) -> round.name.lowercase() }.eachCount()
            val (finals, others) = all.partition { (_, round) -> round.name.contains("grand final", ignoreCase = true) }
            return (others + finals).map { (type, round) ->
                val isAmbiguous = (names[round.name.lowercase()] ?: 0) > 1
                val title = if (isAmbiguous && type.isNotEmpty()) "${type.capitalizedWords()}: ${round.name}" else round.name
                Round(title, round.matches)
            }
        }
    }
}

/** A bracket match's grey line: its day, or that it is live. */
fun V3EventMatch.note(now: Instant, zone: ZoneId, locale: Locale): String = when {
    MatchFacts(this).status == V3MatchStatus.Live -> "Live"
    startsAt != null -> MatchDay.title(startsAt, now, zone, locale)
    else -> statusText.nilIfBlank() ?: dateText.nilIfBlank() ?: "Date to be decided"
}

// Player stats

enum class EventStatSort(
    /** Its name, or the abbreviation everyone knows. */
    val title: String,
    /** The abbreviation spelled out, for where one is chosen. */
    val explanation: String?,
    private val fractionDigits: Int,
    val value: (V3EventPlayerStats) -> Double?,
) {
    Rating("Rating", null, 2, { it.rating }),
    AverageCombatScore("ACS", "Average combat score", 0, { it.averageCombatScore }),
    KillDeathRatio("K/D", "Kills per death", 2, { it.killDeathRatio }),
    AverageDamagePerRound("ADR", "Average damage per round", 1, { it.averageDamagePerRound }),
    Kast("KAST", "Rounds with a kill, assist, survival or trade", 0, { it.kastPercent }),
    Kills("Kills", null, 0, { it.kills?.toDouble() }),
    ;

    fun formatted(stats: V3EventPlayerStats, locale: Locale): String {
        val number = value(stats)?.let { FlankNumbers.decimal(it, fractionDigits, locale) } ?: return "–"
        return if (this == Kast) "$number%" else number
    }

    /** Best first; players without the number last. */
    fun sorted(players: List<V3EventPlayerStats>): List<V3EventPlayerStats> =
        players.sortedWith(compareByDescending(nullsFirst()) { value(it) })
}

fun V3EventPlayerStats.accessibilityLabel(rank: Int, locale: Locale): String = (
    listOfNotNull("$rank", player.name, organization.nilIfBlank()) +
        EventStatSort.entries.filter { it.value(this) != null }.map { "${it.title} ${it.formatted(this, locale)}" }
    ).joinToString(", ")
