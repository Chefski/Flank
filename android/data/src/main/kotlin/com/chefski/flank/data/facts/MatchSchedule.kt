package com.chefski.flank.data.facts

import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchSource
import com.chefski.flank.data.nilIfBlank
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** When a match starts or started, as well as its list could say. */
data class MatchSchedule(
    val startsAt: Instant,
    /** False when only the day is known. The clock time is then made up and must not be shown. */
    val hasTime: Boolean,
)

/**
 * When the match starts or started. The results list has no `startsAt`, only the day and time
 * VLR.GG prints, which are US Eastern; reading them as such puts a late American match on the
 * right day for everyone else.
 *
 * An event's own match list prints them too, and there they win: its `startsAt` can be weeks
 * or months off, while the printed time agrees with the event's bracket.
 */
fun V3Match.schedule(zone: ZoneId = ZoneId.systemDefault()): MatchSchedule? {
    val exact = startsAt?.let { MatchSchedule(it, hasTime = true) }
    if (source != V3MatchSource.Event && exact != null) return exact
    return PrintedSchedule.read(display.date.nilIfBlank(), display.time.nilIfBlank(), zone) ?: exact
}

fun V3Match.scheduledAt(zone: ZoneId = ZoneId.systemDefault()): Instant? = schedule(zone)?.startsAt

fun V3Match.hasStartTime(zone: ZoneId = ZoneId.systemDefault()): Boolean = schedule(zone)?.hasTime ?: false

private object PrintedSchedule {
    private val printedZone: ZoneId = ZoneId.of("America/New_York")
    private val dayFormat = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US)
    private val timeFormat: DateTimeFormatter =
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("h:mm a").toFormatter(Locale.US)

    /**
     * Dates read before. Lists are grouped by day each time they are drawn, and reading a few
     * hundred dates takes longer than a frame. A date is a few bytes, and a session only ever
     * sees so many.
     */
    private val known = ConcurrentHashMap<Triple<String, String?, ZoneId>, MatchSchedule>()

    /** Reads "Mon, December 21, 2026" and "11:30 AM". */
    fun read(day: String?, time: String?, zone: ZoneId): MatchSchedule? {
        if (day == null) return null
        val key = Triple(day, time, zone)
        known[key]?.let { return it }
        // The weekday adds nothing, and must not cost the date if it is ever wrong.
        val date = parse { LocalDate.parse(day.substringAfter(',').trim(), dayFormat) } ?: return null
        val clock = time?.let { parse { LocalTime.parse(it, timeFormat) } }
        val schedule = if (clock != null) {
            MatchSchedule(date.atTime(clock).atZone(printedZone).toInstant(), hasTime = true)
        } else {
            // Noon where the reader is, so that it stays on the printed day.
            MatchSchedule(date.atTime(LocalTime.NOON).atZone(zone).toInstant(), hasTime = false)
        }
        known[key] = schedule
        return schedule
    }

    private inline fun <Value> parse(read: () -> Value): Value? = try {
        read()
    } catch (_: DateTimeException) {
        null
    }
}

/** Matches of one local day, in the order they were given. */
data class MatchDay(
    /** Null when the matches have no date yet. */
    val date: LocalDate?,
    val matches: List<V3Match>,
) {
    companion object {
        /**
         * Splits a list into days, in order of first appearance. Matches without a date come
         * last, together.
         */
        fun grouping(matches: List<V3Match>, zone: ZoneId = ZoneId.systemDefault()): List<MatchDay> {
            val days = matches.groupBy { it.scheduledAt(zone)?.dayIn(zone) }
            return days.mapNotNull { (date, matches) -> date?.let { MatchDay(it, matches) } } +
                listOfNotNull(days[null]?.let { MatchDay(null, it) })
        }

        /**
         * "Today", "Tomorrow", "Sunday 27 December". The year only joins in when the day is far
         * enough away for it to be in doubt.
         */
        fun title(date: LocalDate?, now: Instant, zone: ZoneId, locale: Locale): String {
            if (date == null) return "Date to be decided"
            val today = now.dayIn(zone)
            return when (ChronoUnit.DAYS.between(today, date)) {
                0L -> "Today"
                1L -> "Tomorrow"
                -1L -> "Yesterday"
                else -> if (FlankDates.isYearInDoubt(date, today)) {
                    FlankDates.weekdayAndFullDay(date, locale)
                } else {
                    FlankDates.weekdayAndDay(date, locale)
                }
            }
        }

        fun title(startsAt: Instant?, now: Instant, zone: ZoneId, locale: Locale): String =
            title(startsAt?.dayIn(zone), now, zone, locale)
    }
}
