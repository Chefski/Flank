package com.chefski.flank.data.facts

import android.text.format.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAccessor
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * How someone with this locale reads the app: in English, like all of its texts, with the order
 * and signs of their own region.
 */
val Locale.inEnglish: Locale
    get() {
        if (language == "en") return this
        val own = Locale.Builder().setLanguage("en").setRegion(country).build()
        // Where nobody has written down how English is used, which would then be read as American.
        return if (own in writtenEnglish) own else Locale.forLanguageTag("en-001")
    }

private val writtenEnglish by lazy { Locale.getAvailableLocales().filterTo(HashSet()) { it.language == "en" } }

/**
 * Dates the way the user's region writes them. Everything that shows a time also takes whether they use the
 * 24-hour clock, which is a system setting of its own.
 */
object FlankDates {
    // Finding the pattern for a locale is slow, and a list needs the same one for every row.
    private val formatters = ConcurrentHashMap<Pair<Locale, String>, DateTimeFormatter>()

    /** "16:30" or "4:30 PM". */
    fun time(instant: Instant, zone: ZoneId, locale: Locale, is24Hour: Boolean): String =
        format(instant.atZone(zone), clock(is24Hour), locale)

    /** "Sunday 27 December". */
    fun weekdayAndDay(date: LocalDate, locale: Locale): String = format(date, "EEEEdMMMM", locale)

    /** "Sunday 27 December 2026". */
    fun weekdayAndFullDay(date: LocalDate, locale: Locale): String = format(date, "EEEEdMMMMy", locale)

    /** "Sun 27 Dec". */
    fun shortWeekdayAndDay(date: LocalDate, locale: Locale): String = format(date, "EEEdMMM", locale)

    /** "Sunday". */
    fun weekday(date: LocalDate, locale: Locale): String = format(date, "EEEE", locale)

    /** "27 December". */
    fun day(date: LocalDate, locale: Locale): String = format(date, "dMMMM", locale)

    /** "27 December 2026". */
    fun fullDay(date: LocalDate, locale: Locale): String = format(date, "dMMMMy", locale)

    /** "27 Dec". */
    fun shortDay(date: LocalDate, locale: Locale): String = format(date, "dMMM", locale)

    /** "27 Dec 2026". */
    fun shortFullDay(date: LocalDate, locale: Locale): String = format(date, "dMMMy", locale)

    /** "27 Dec, 16:30". */
    fun shortDayAndTime(instant: Instant, zone: ZoneId, locale: Locale, is24Hour: Boolean): String =
        format(instant.atZone(zone), "dMMM" + clock(is24Hour), locale)

    /** "27 Dec 2026, 16:30". */
    fun shortFullDayAndTime(instant: Instant, zone: ZoneId, locale: Locale, is24Hour: Boolean): String =
        format(instant.atZone(zone), "dMMMy" + clock(is24Hour), locale)

    /** "27 December 2026 at 16:30". */
    fun fullDayAndTime(instant: Instant, zone: ZoneId, locale: Locale, is24Hour: Boolean): String =
        format(instant.atZone(zone), "dMMMMy" + clock(is24Hour), locale)

    /** "27 Dec", with the year once it is in doubt. */
    fun recentDay(date: LocalDate, now: Instant, zone: ZoneId, locale: Locale): String =
        if (isYearInDoubt(date, now.atZone(zone).toLocalDate())) shortFullDay(date, locale) else shortDay(date, locale)

    /** The year only joins in when the day is far enough away. */
    internal fun isYearInDoubt(date: LocalDate, today: LocalDate): Boolean =
        abs(ChronoUnit.DAYS.between(today, date)) > 180

    private fun clock(is24Hour: Boolean) = if (is24Hour) "Hm" else "hm"

    private fun format(value: TemporalAccessor, skeleton: String, locale: Locale): String =
        formatters.getOrPut(locale to skeleton) { formatter(locale, skeleton) }.format(value)

    private fun formatter(locale: Locale, skeleton: String): DateTimeFormatter = try {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    } catch (_: IllegalArgumentException) {
        // A few locales use fields that java.time doesn't know.
        val hasTime = skeleton.endsWith("m")
        when {
            !hasTime -> DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            skeleton.length == 2 -> DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
            else -> DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        }.withLocale(locale)
    }
}

internal fun Instant.dayIn(zone: ZoneId): LocalDate = atZone(zone).toLocalDate()
