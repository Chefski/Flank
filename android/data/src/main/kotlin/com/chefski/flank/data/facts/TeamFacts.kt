package com.chefski.flank.data.facts

import com.chefski.flank.data.capitalizedWords
import com.chefski.flank.data.isSameName
import com.chefski.flank.data.model.SearchEntity
import com.chefski.flank.data.model.V2EventPlacement
import com.chefski.flank.data.model.V2ProfileMatch
import com.chefski.flank.data.model.V2TeamFixture
import com.chefski.flank.data.model.V2TeamGroupedRoster
import com.chefski.flank.data.model.V2TeamMapStat
import com.chefski.flank.data.model.V2TeamProfile
import com.chefski.flank.data.model.V2TeamRosterMember
import com.chefski.flank.data.model.V2TeamTransaction
import com.chefski.flank.data.model.V3Image
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.parseApiDay
import com.chefski.flank.data.sentenceCase
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.max

object ProfilePicture {
    /**
     * Null for VLR.GG's generic logo and silhouette, so the team's or player's own initial
     * stands in instead.
     */
    fun real(url: String?): String? =
        url.nilIfBlank()?.takeUnless { image -> SearchEntity.placeholderImagePaths.any(image::endsWith) }
}

/** "Rank 24 · Türkiye". */
val V2TeamProfile.summary: String?
    get() = listOfNotNull(
        rating?.rank.nilIfBlank()?.let { "Rank $it" },
        (countryName ?: country).nilIfBlank()?.takeUnless { country.equals("un", ignoreCase = true) },
    ).joinToString(" · ").nilIfBlank()

/** Without VLR.GG's generic logo. */
val V2TeamProfile.image: V3Image
    get() = V3Image(ProfilePicture.real(logo), ProfilePicture.real(logoLight), ProfilePicture.real(logoDark))

// Schedule

object TeamFixtureSchedule {
    data class Item(val fixture: V2TeamFixture, val day: LocalDate?)

    data class Day(val date: LocalDate?, val items: List<IndexedValue<Item>>)

    /**
     * Rows that read the light match detail for an exact start time and status, beyond the ones
     * dated today or earlier. Capped so a long list doesn't scrape a match page per row.
     */
    const val HYDRATED_ROW_LIMIT = 3

    /**
     * The team page lists recent results alongside upcoming matches, without scores or a status,
     * so this keeps cards dated from yesterday on (vlr.gg's dates can be a day behind the
     * viewer's zone), soonest first. Undated cards go last.
     */
    fun upcoming(fixtures: List<V2TeamFixture>, now: Instant, zone: ZoneId): List<Item> {
        val cutoff = now.dayIn(zone).minusDays(1)
        return fixtures.distinctBy { it.matchId }
            .map { Item(it, parseApiDay(it.date)) }
            .filter { it.day == null || it.day >= cutoff }
            .sortedWith(compareBy(nullsLast()) { it.day })
    }

    /**
     * Drops fixtures whose match detail says they're over, so yesterday's results don't show as
     * upcoming.
     */
    fun hidingCompleted(items: List<Item>, details: Map<String, V3MatchDetail>): List<Item> =
        items.filter { details[it.fixture.matchId]?.status != V3MatchStatus.Completed }

    /**
     * The first few rows, plus any dated today or earlier, since those may already be live or
     * finished.
     */
    fun shouldHydrate(item: Item, index: Int, now: Instant, zone: ZoneId): Boolean =
        index < HYDRATED_ROW_LIMIT || (item.day != null && item.day <= now.dayIn(zone))

    /** Whether a fixture can be shown as a match card, which needs its detail. */
    fun hasCard(fixture: V2TeamFixture, unavailable: Set<String>): Boolean =
        fixture.numericId != null && fixture.matchId !in unavailable

    /** Everything the card of the first match doesn't show, split into days. */
    fun days(
        visible: List<Item>,
        details: Map<String, V3MatchDetail>,
        unavailable: Set<String>,
        zone: ZoneId,
    ): List<Day> {
        val days = mutableListOf<Day>()
        for (entry in visible.withIndex()) {
            val fixture = entry.value.fixture
            if (entry.index == 0 && hasCard(fixture, unavailable)) continue
            val date = details[fixture.matchId]?.startsAt?.dayIn(zone) ?: entry.value.day
            val last = days.lastOrNull()
            if (last != null && last.date == date) {
                days[days.lastIndex] = last.copy(items = last.items + entry)
            } else {
                days += Day(date, listOf(entry))
            }
        }
        return days
    }
}

/** An upcoming match from the side of the team whose page this is. */
data class TeamFixtureFacts(
    val opponentName: String,
    val opponentImage: V3Image,
    val eventLine: String,
) {
    companion object {
        fun of(fixture: V2TeamFixture, teamName: String, detail: V3MatchDetail?): TeamFixtureFacts {
            // The team page lists its own team first; the names decide only when it doesn't.
            val isSecond = fixture.team2.name?.isSameName(teamName) == true &&
                fixture.team1.name?.isSameName(teamName) != true
            val opponent = if (isSecond) fixture.team1 else fixture.team2
            val known = detail?.teams?.firstOrNull { it.name.isSameName(opponent.name) }
                ?: detail?.teams?.getOrNull(if (isSecond) 0 else 1)
            return TeamFixtureFacts(
                opponentName = opponent.name.nilIfBlank() ?: known?.name ?: "TBD",
                opponentImage = known?.image?.takeIf { it.preferred(isDark = false) != null }
                    ?: V3Image(url = ProfilePicture.real(opponent.logo)),
                eventLine = if (detail == null) {
                    fixture.event.orEmpty()
                } else {
                    listOfNotNull(
                        EventNameFormatter.cardName(detail.event.name),
                        detail.event.series.nilIfBlank() ?: fixture.event.nilIfBlank(),
                    ).joinToString(" · ")
                },
            )
        }
    }
}

/** "in 2d 5h", "in 1h 20m", "in 5m" or "Starting". */
fun countdownText(to: Instant, now: Instant): String {
    val seconds = Duration.between(now, to).seconds
    if (seconds <= 0) return "Starting"
    val days = seconds / 86_400
    val hours = seconds % 86_400 / 3600
    val minutes = seconds % 3600 / 60
    return when {
        days > 0 -> "in ${days}d ${hours}h"
        hours > 0 -> "in ${hours}h ${minutes}m"
        else -> "in ${max(minutes, 1)}m"
    }
}

// Maps

object TeamMapPercent {
    /** Parses vlr.gg's "64%"; "-" (no games) gives null. */
    fun parse(value: String?): Double? = value?.trim()?.replace("%", "")?.toDoubleOrNull()?.div(100)

    fun rate(won: Int?, lost: Int?, fallback: String?): Double? {
        val total = (won ?: 0) + (lost ?: 0)
        return if (total > 0) (won ?: 0).toDouble() / total else parse(fallback)
    }
}

val V2TeamMapStat.played: Int get() = max(games ?: 0, (wins ?: 0) + (losses ?: 0))
val V2TeamMapStat.record: String get() = "${wins ?: 0}–${losses ?: 0}"
val V2TeamMapStat.winRate: Double? get() = TeamMapPercent.rate(wins, losses, winPercent)
val V2TeamMapStat.attackRoundRate: Double?
    get() = TeamMapPercent.rate(attackRoundsWon, attackRoundsLost, attackRoundWinPercent)
val V2TeamMapStat.defenseRoundRate: Double?
    get() = TeamMapPercent.rate(defenseRoundsWon, defenseRoundsLost, defenseRoundWinPercent)

fun V2TeamMapStat.accessibilityLabel(locale: Locale): String = listOfNotNull(
    map,
    "$played maps played",
    "${wins ?: 0} wins, ${losses ?: 0} losses",
    winRate?.let { "${FlankNumbers.percent(it, locale)} win rate" },
    attackRoundRate?.let { "attack rounds won ${FlankNumbers.percent(it, locale)}" },
    defenseRoundRate?.let { "defence rounds won ${FlankNumbers.percent(it, locale)}" },
).joinToString(", ")

/** How a team does on the maps it played, most played first. */
data class TeamMapsSummary(val maps: List<V2TeamMapStat>) {
    val played: Int get() = maps.sumOf { it.played }
    val wins: Int get() = maps.sumOf { it.wins ?: 0 }
    val losses: Int get() = maps.sumOf { it.losses ?: 0 }
    val record: String get() = "$wins–$losses"
    val winRate: Double? get() = TeamMapPercent.rate(wins, losses, null)

    /** Ignores one-off picks so a single win doesn't make a map the "best". */
    val best: V2TeamMapStat?
        get() = maps.filter { it.played >= 3 }.maxByOrNull { it.winRate ?: 0.0 }?.takeIf { it.winRate != null }

    companion object {
        fun of(stats: List<V2TeamMapStat>): TeamMapsSummary = TeamMapsSummary(
            stats.filter { it.played > 0 }.sortedWith(compareByDescending<V2TeamMapStat> { it.played }.thenBy { it.map }),
        )
    }
}

// Roster

data class RosterGroup(val title: String, val members: List<V2TeamRosterMember>) {
    companion object {
        /** Coaches and analysts among the active players move to Staff. */
        fun of(roster: V2TeamGroupedRoster?): List<RosterGroup> {
            if (roster == null) return emptyList()
            val (staff, players) = roster.active.partition { it.isStaffMember }
            val (substitutes, regulars) = players.partition { it.isSubstitute }
            return listOf(
                RosterGroup("Players", regulars),
                RosterGroup("Substitutes", substitutes),
                RosterGroup("Staff", staff + roster.staff),
                RosterGroup("Benched", roster.benched),
                RosterGroup("Former", roster.former),
            ).filter { it.members.isNotEmpty() }
        }
    }
}

/** "Captain · Joined 2 Jan 2024 · Jordan". */
fun V2TeamRosterMember.details(locale: Locale): String? {
    val joined = parseApiDay(dateJoined)?.let { FlankDates.shortFullDay(it, locale) }
    val left = parseApiDay(dateLeft)?.let { FlankDates.shortFullDay(it, locale) }
    val tenure = when {
        joined != null && left != null -> "$joined – $left"
        joined != null -> "Joined $joined"
        left != null -> "Left $left"
        else -> null
    }
    return listOfNotNull(
        "Captain".takeIf { isCaptain == true },
        role.nilIfBlank()?.sentenceCase() ?: "Staff".takeIf { isStaff == true },
        tenure,
        realName.nilIfBlank(),
    ).joinToString(" · ").nilIfBlank()
}

// Transfers

data class TeamTransfer(val transaction: V2TeamTransaction) {
    enum class Kind { Joined, Left, Inactive, Other }

    private val action = transaction.action?.trim()?.lowercase().orEmpty()

    val day: LocalDate? = parseApiDay(transaction.date)
    val playerName: String get() = transaction.player?.name.nilIfBlank() ?: "Unknown player"
    val playerId: Int? get() = transaction.player?.id?.toIntOrNull()

    val kind: Kind = when {
        "join" in action || "sign" in action -> Kind.Joined
        "leave" in action || "left" in action || "release" in action || "depart" in action -> Kind.Left
        "inactive" in action || "bench" in action -> Kind.Inactive
        else -> Kind.Other
    }

    val title: String
        get() = if (kind == Kind.Other) action.capitalizedWords().ifEmpty { "Move" } else kind.name

    /** The scraper can put the reference link where the position belongs; skip URLs. */
    val role: String?
        get() = transaction.role.nilIfBlank()
            ?.takeUnless { it.startsWith("http", ignoreCase = true) || "://" in it }
            ?.sentenceCase()

    /** The year is in the heading above. */
    fun details(locale: Locale): String? = listOfNotNull(
        day?.let { FlankDates.day(it, locale) },
        role,
        countryName(transaction.player?.country, locale),
    ).joinToString(" · ").nilIfBlank()

    fun accessibilityLabel(locale: Locale): String = listOfNotNull(
        playerName,
        title,
        role,
        countryName(transaction.player?.country, locale),
        day?.let { FlankDates.fullDay(it, locale) },
    ).joinToString(", ")

    data class Year(val title: String?, val transfers: List<TeamTransfer>)

    companion object {
        /** Groups consecutive entries by year when they are dated; the feed is newest first. */
        fun years(transfers: List<TeamTransfer>): List<Year> {
            if (transfers.isEmpty()) return emptyList()
            if (transfers.all { it.day == null }) return listOf(Year(null, transfers))
            val years = mutableListOf<Year>()
            for (transfer in transfers) {
                val title = transfer.day?.year?.toString() ?: "Undated"
                val last = years.lastOrNull()
                if (last?.title == title) {
                    years[years.lastIndex] = last.copy(transfers = last.transfers + transfer)
                } else {
                    years += Year(title, listOf(transfer))
                }
            }
            return years
        }
    }
}

// Finished matches

enum class MatchOutcome { Won, Lost }

/** From the side of the team or player whose page this is. */
val V2ProfileMatch.outcome: MatchOutcome?
    get() = when (result?.lowercase()) {
        "win" -> MatchOutcome.Won
        "loss" -> MatchOutcome.Lost
        else -> null
    }

/** VLR.GG puts the page's own team first, whichever side it played on. */
val V2ProfileMatch.opponentName: String get() = team2.name.nilIfBlank() ?: "TBD"

val V2ProfileMatch.opponentLogo: String?
    get() = ProfilePicture.real(
        listing?.teams?.firstOrNull { it.name == team2.name }?.logo.nilIfBlank() ?: team2.logo,
    )

/** The flat `event` runs the event and stage together ("RBHG 2026D2"). */
val V2ProfileMatch.eventName: String? get() = listing?.event?.name.nilIfBlank() ?: event.nilIfBlank()

val V2ProfileMatch.eventLine: String?
    get() {
        val listed = listing?.event
        val name = listed?.name.nilIfBlank() ?: return event.nilIfBlank()
        return listOfNotNull(name, listed?.stage.nilIfBlank(), listed?.series.nilIfBlank()).joinToString(" · ")
    }

/** The flat `date` can have the time stuck to it ("2026/12/117:20 pm"). */
val V2ProfileMatch.day: LocalDate? get() = parseApiDay(listing?.display?.date) ?: parseApiDay(date?.take(10))

/** "Won 2–1". */
val V2ProfileMatch.resultText: String
    get() {
        val score = score.nilIfBlank()?.replace(':', '–') ?: return result.nilIfBlank()?.sentenceCase() ?: "–"
        return when (outcome) {
            MatchOutcome.Won -> "Won $score"
            MatchOutcome.Lost -> "Lost $score"
            null -> score
        }
    }

/** The day first: a long event name can lose its end, the day can't. */
fun V2ProfileMatch.details(now: Instant, zone: ZoneId, locale: Locale): String =
    listOfNotNull(day?.let { FlankDates.recentDay(it, now, zone, locale) }, eventName).joinToString(" · ")

/** The last few results in one number. Hide it along with them. */
data class RecentForm(val wins: Int, val matches: Int) {
    val record: String get() = "$wins–${matches - wins}"

    companion object {
        fun of(matches: List<V2ProfileMatch>): RecentForm? {
            val outcomes = matches.take(10).mapNotNull { it.outcome }
            return if (outcomes.isEmpty()) null else RecentForm(outcomes.count { it == MatchOutcome.Won }, outcomes.size)
        }
    }
}

// Event results

/** Some results only say it in the series: "Main Event – 1st". */
val V2EventPlacement.shortPlacement: String?
    get() = placement.nilIfBlank() ?: series?.substringAfter(" – ", "").nilIfBlank()

/** "Main Event" for "Main Event – 1st" when that only repeats the placement. */
val V2EventPlacement.stage: String?
    get() = series.nilIfBlank()?.let { series ->
        shortPlacement?.let { series.removeSuffix(" – $it") } ?: series
    }.nilIfBlank()

/** Null when the event's own name already says it. */
val V2EventPlacement.year: String?
    get() = date.nilIfBlank()?.takeUnless { it in EventNameFormatter.cardName(event) }

/** The prize, or else the year. The prize gives the place away. */
val V2EventPlacement.support: String? get() = prize.nilIfBlank() ?: year
