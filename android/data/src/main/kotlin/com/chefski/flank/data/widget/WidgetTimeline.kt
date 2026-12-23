package com.chefski.flank.data.widget

import com.chefski.flank.data.api.InstantSerializer
import com.chefski.flank.data.facts.FlankDates
import com.chefski.flank.data.facts.dayIn
import com.chefski.flank.data.model.FavoriteTeam
import com.chefski.flank.data.model.FavoriteTeamMatcher
import com.chefski.flank.data.model.WidgetMatch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable

/** When a match starts, as well as the API could say. */
sealed interface WidgetMatchStart {
    val date: Instant?

    data class Exact(override val date: Instant) : WidgetMatchStart

    /** Worked out from "1h 31m" and when that was fetched, so good to a few minutes. */
    data class About(override val date: Instant) : WidgetMatchStart

    /** Worked out from "5d 2h" or "2w 5d", so the time of day isn't known. */
    data class Roughly(override val date: Instant) : WidgetMatchStart

    data object Unknown : WidgetMatchStart {
        override val date: Instant? get() = null
    }

    /** The start in words, as of [now]: when the widget is drawn, not when it was fetched. */
    fun text(now: Instant, zone: ZoneId, locale: Locale, is24Hour: Boolean): String {
        date?.let { if (it <= now) return "Starting now" }
        return when (this) {
            is Exact -> "${day(date, now, zone, locale)}, ${FlankDates.time(date, zone, locale, is24Hour)}"
            is About -> {
                // The countdown is minutes old by the time it arrives; 15:02 means 15:00.
                val rounded = Instant.ofEpochSecond((date.epochSecond / 300.0).roundToLong() * 300)
                "${day(rounded, now, zone, locale)}, about ${FlankDates.time(rounded, zone, locale, is24Hour)}"
            }
            is Roughly -> {
                val left = Duration.between(now, date)
                if (left < Duration.ofDays(1)) day(date, now, zone, locale) else "Starts in ${longest(left)}"
            }
            Unknown -> "Time to be confirmed"
        }
    }

    private fun day(date: Instant, now: Instant, zone: ZoneId, locale: Locale): String {
        val day = date.dayIn(zone)
        return when (ChronoUnit.DAYS.between(now.dayIn(zone), day)) {
            0L -> "Today"
            1L -> "Tomorrow"
            else -> FlankDates.shortWeekdayAndDay(day, locale)
        }
    }

    /** "5 days", "2 weeks" or "1 month". */
    private fun longest(duration: Duration): String {
        val days = duration.toDays()
        val (count, unit) = when {
            days >= 30 -> days / 30 to "month"
            days >= 7 -> days / 7 to "week"
            else -> days to "day"
        }
        return if (count == 1L) "1 $unit" else "$count ${unit}s"
    }

    companion object {
        private val units = mapOf(
            "m" to Duration.ofMinutes(1),
            "h" to Duration.ofHours(1),
            "d" to Duration.ofDays(1),
            "w" to Duration.ofDays(7),
            "mo" to Duration.ofDays(30),
            "y" to Duration.ofDays(365),
        )
        private val part = Regex("([0-9]{1,6})([a-z]+)")

        fun of(match: WidgetMatch, fetchedAt: Instant): WidgetMatchStart {
            match.startsAt?.let { return Exact(it) }
            val parts = match.display?.relative?.trim()?.lowercase().orEmpty().split(' ').filter { it.isNotEmpty() }
            if (parts.isEmpty()) return Unknown
            var date = fetchedAt
            var hasMinutes = false
            // VLR.GG's countdowns: "31m", "1h 31m", "5d 2h", "2w 5d", "1mo".
            for (text in parts) {
                val (count, unit) = part.matchEntire(text)?.destructured ?: return Unknown
                val length = units[unit] ?: return Unknown
                date += length.multipliedBy(count.toLong())
                hasMinutes = hasMinutes || unit == "m"
            }
            return if (hasMinutes) About(date) else Roughly(date)
        }
    }
}

/** A match list and when it was current. */
@Serializable
data class WidgetSnapshot(
    @Serializable(with = InstantSerializer::class) val fetchedAt: Instant,
    val matches: List<WidgetMatch>,
)

/** Decides what a widget shows and when it should refresh. */
object MatchWidgetPicker {
    /** How long a match stays "next" after its start before the one after it takes over. */
    val startGrace: Duration = Duration.ofMinutes(15)

    /** Older scores than this aren't shown as live: the match has probably ended. */
    val liveLifetime: Duration = Duration.ofHours(2)

    /** How long to believe a list about a match without any start time. */
    val unknownStartLifetime: Duration = Duration.ofDays(1)

    /** The next match to start: the first with a favourite team, otherwise the first of all. */
    fun next(snapshot: WidgetSnapshot?, favorites: List<FavoriteTeam>, at: Instant): WidgetMatch? {
        val ahead = snapshot?.matches.orEmpty().filter { isAhead(it, snapshot!!, at) }
        val matcher = FavoriteTeamMatcher(favorites)
        return ahead.firstOrNull { it.involvesFavorite(matcher) } ?: ahead.firstOrNull()
    }

    fun hasFavorite(snapshot: WidgetSnapshot, favorites: List<FavoriteTeam>, at: Instant): Boolean {
        val matcher = FavoriteTeamMatcher(favorites)
        return snapshot.matches.any { isAhead(it, snapshot, at) && it.involvesFavorite(matcher) }
    }

    /** Live matches with favourite teams' first, otherwise in the API's order. */
    fun live(snapshot: WidgetSnapshot?, favorites: List<FavoriteTeam>, at: Instant): List<WidgetMatch> {
        if (snapshot == null || !isCurrent(snapshot, at)) return emptyList()
        val matcher = FavoriteTeamMatcher(favorites)
        val (mine, others) = snapshot.matches.filter { it.isLive }.partition { it.involvesFavorite(matcher) }
        return mine + others
    }

    /** Whether [snapshot] is recent enough to say what is, or isn't, live. */
    fun isCurrent(snapshot: WidgetSnapshot?, at: Instant): Boolean =
        snapshot != null && Duration.between(snapshot.fetchedAt, at) < liveLifetime

    /**
     * When the widget's content changes without new data: a match starts and the next one takes
     * its place, the live list becomes too old to go by, or "tomorrow" becomes "today". These
     * have to be planned, as the next refresh can be late or fail.
     */
    fun changeDates(
        live: WidgetSnapshot?,
        upcoming: WidgetSnapshot?,
        now: Instant,
        zone: ZoneId,
    ): List<Instant> {
        val always = mutableListOf<Instant>()
        val today: LocalDate = now.dayIn(zone)
        (1L..2L).mapTo(always) { today.plusDays(it).atStartOfDay(zone).toInstant() }
        upcoming?.let { always += it.fetchedAt + unknownStartLifetime }

        val expiry = live?.let { it.fetchedAt + liveLifetime }
        expiry?.let(always::add)
        // Upcoming matches are hidden until the scores expire.
        val hiddenUntil = expiry?.takeIf { live(live, emptyList(), now).isNotEmpty() } ?: now

        val horizon = now + Duration.ofHours(48)
        val nearestStarts = upcoming?.matches.orEmpty()
            .mapNotNull { WidgetMatchStart.of(it, upcoming!!.fetchedAt).date?.plus(startGrace) }
            .filter { it > hiddenUntil && it < horizon }
            .distinct().sorted().take(10)
        return (nearestStarts + always.filter { it > now }).distinct().sorted()
    }

    /**
     * When to ask for new data. Live scores are asked for every 15 minutes, and only while
     * something is live: a widget nobody looks at mustn't cost battery.
     */
    fun refreshDate(
        showsLive: Boolean,
        live: WidgetSnapshot?,
        upcoming: WidgetSnapshot?,
        failed: Boolean,
        now: Instant,
    ): Instant {
        val soonest = now + Duration.ofMinutes(15)
        if (failed) return now + Duration.ofMinutes(30)
        if (showsLive && live(live, emptyList(), now).isNotEmpty()) return soonest

        val latest = now + Duration.ofHours(if (showsLive) 1 else 2)
        val nextStart = upcoming?.matches.orEmpty()
            .mapNotNull { WidgetMatchStart.of(it, upcoming!!.fetchedAt).date }
            .filter { it > now }
            .minOrNull() ?: return latest
        // A few minutes after the start, when the match should be listed as live.
        return minOf(latest, maxOf(soonest, nextStart + Duration.ofMinutes(5)))
    }

    private fun isAhead(match: WidgetMatch, snapshot: WidgetSnapshot, at: Instant): Boolean {
        if (!match.isScheduled) return false
        val start = WidgetMatchStart.of(match, snapshot.fetchedAt).date
            ?: return Duration.between(snapshot.fetchedAt, at) < unknownStartLifetime
        return start + startGrace > at
    }
}

/** What a widget shows from [date] on. */
data class MatchWidgetEntry(
    val date: Instant,
    /** Live matches, favourites first. Always empty for the next match widget. */
    val live: List<WidgetMatch> = emptyList(),
    /** A recent answer said no match is live, as opposed to not knowing. */
    val isNothingLive: Boolean = false,
    val next: WidgetMatch? = null,
    /** False when no upcoming list could be loaded, so a missing [next] means nothing. */
    val hasUpcomingList: Boolean = true,
    val nextStart: WidgetMatchStart = WidgetMatchStart.Unknown,
    /** When the matches shown were fetched, or null when nothing could be loaded. */
    val updatedAt: Instant? = null,
) {
    companion object {
        fun of(
            date: Instant,
            live: WidgetSnapshot?,
            upcoming: WidgetSnapshot?,
            favorites: List<FavoriteTeam>,
            liveLimit: Int,
        ): MatchWidgetEntry {
            val liveMatches = MatchWidgetPicker.live(live, favorites, date)
            if (liveMatches.isNotEmpty()) {
                return MatchWidgetEntry(date, live = liveMatches.take(liveLimit), updatedAt = live?.fetchedAt)
            }
            val next = MatchWidgetPicker.next(upcoming, favorites, date)
            val isNothingLive = MatchWidgetPicker.isCurrent(live, date)
            return MatchWidgetEntry(
                date = date,
                isNothingLive = isNothingLive,
                next = next,
                hasUpcomingList = upcoming != null,
                nextStart = if (next == null || upcoming == null) {
                    WidgetMatchStart.Unknown
                } else {
                    WidgetMatchStart.of(next, upcoming.fetchedAt)
                },
                // "Nothing live" is only as recent as the older of the two lists.
                updatedAt = listOfNotNull(live?.fetchedAt.takeIf { isNothingLive }, upcoming?.fetchedAt).minOrNull(),
            )
        }
    }

    /**
     * How old the data is, "Updated 16:30". Always worth saying: the system decides when a widget
     * refreshes, so even live scores lag.
     */
    fun updatedText(zone: ZoneId, locale: Locale, is24Hour: Boolean): String? = updatedAt?.let {
        // A date too once the time alone would read as today's.
        val isToday = it.dayIn(zone) == date.dayIn(zone)
        val time = if (isToday) {
            FlankDates.time(it, zone, locale, is24Hour)
        } else {
            FlankDates.shortDayAndTime(it, zone, locale, is24Hour)
        }
        "Updated $time"
    }
}

/** What a widget shows now and later without new data, and when to get some. */
data class MatchWidgetTimeline(
    /** The first is for now; each lasts until the next one's date. */
    val entries: List<MatchWidgetEntry>,
    val refreshAt: Instant,
) {
    companion object {
        /**
         * @param showsLive Whether this is the live scores widget, rather than the next match one.
         * @param liveLimit How many live matches fit.
         * @param failed Whether one of the lists is only a saved copy because loading it failed.
         */
        fun of(
            showsLive: Boolean,
            live: WidgetSnapshot?,
            upcoming: WidgetSnapshot?,
            failed: Boolean,
            favorites: List<FavoriteTeam>,
            liveLimit: Int,
            now: Instant,
            zone: ZoneId,
        ): MatchWidgetTimeline {
            val shownLive = live.takeIf { showsLive }
            val dates = listOf(now) + MatchWidgetPicker.changeDates(shownLive, upcoming, now, zone)
            return MatchWidgetTimeline(
                entries = dates.map { MatchWidgetEntry.of(it, shownLive, upcoming, favorites, liveLimit) },
                refreshAt = MatchWidgetPicker.refreshDate(showsLive, shownLive, upcoming, failed, now),
            )
        }
    }
}
