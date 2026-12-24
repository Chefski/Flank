package com.chefski.flank.data.facts

import com.chefski.flank.data.model.V3NewsArticle
import com.chefski.flank.data.model.V3NewsSummary
import com.chefski.flank.data.nilIfBlank
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * The article's region as a flag, or null for international and unknown regions, which VLR.GG
 * marks "un" (or leaves out).
 */
val V3NewsSummary.regionFlag: String? get() = countryFlag(regionCode)

/** The region's display name, e.g. "Japan", or null alongside [regionFlag]. */
fun V3NewsSummary.regionName(locale: Locale): String? = when {
    regionFlag == null -> null
    regionCode.equals("eu", ignoreCase = true) -> "Europe"
    else -> countryName(regionCode, locale)
}

/** "Yesterday · raezeri · Brazil", with whatever of it is known. */
fun V3NewsSummary.byline(locale: Locale, day: String? = null): String? =
    listOf(day, authorHandle, regionName(locale)).mapNotNull { it.nilIfBlank() }.joinToString(" · ").nilIfBlank()

/** "raezeri · 14 December 2026 at 06:13". The list only knows the day. */
fun articleByline(
    summary: V3NewsSummary,
    article: V3NewsArticle?,
    zone: ZoneId,
    locale: Locale,
    is24Hour: Boolean,
): String? {
    val author = article?.author?.name.nilIfBlank()?.takeUnless { it == "Unknown" }
        ?: article?.author?.handle.nilIfBlank()
        ?: summary.authorHandle.nilIfBlank()
    val date = article?.publishedAt?.let { FlankDates.fullDayAndTime(it, zone, locale, is24Hour) }
        ?: article?.relativeTime.nilIfBlank()
        ?: summary.publishedDay?.let { FlankDates.fullDay(it, locale) }
    return listOfNotNull(author, date).joinToString(" · ").nilIfBlank()
}

/** News articles that share a publish day, for the sectioned news list. */
data class NewsDaySection(
    /** Null for articles without a usable date. */
    val day: LocalDate?,
    val articles: List<V3NewsSummary>,
) {
    /** "Today", "Yesterday", the weekday within the past week, otherwise the date. */
    fun title(now: Instant, zone: ZoneId, locale: Locale): String {
        if (day == null) return "Earlier"
        val today = now.dayIn(zone)
        return when (ChronoUnit.DAYS.between(day, today)) {
            0L -> "Today"
            1L -> "Yesterday"
            in 2L..6L -> FlankDates.weekday(day, locale)
            else -> if (day.year == today.year) {
                FlankDates.weekdayAndDay(day, locale)
            } else {
                FlankDates.fullDay(day, locale)
            }
        }
    }

    companion object {
        /**
         * Groups [articles] by publish day: one section per day, in the order the feed first
         * reaches each day, keeping the feed's order inside a section. An article out of order
         * (pinned or updated) joins its day's section rather than starting a second one.
         */
        fun group(articles: List<V3NewsSummary>): List<NewsDaySection> =
            articles.groupBy { it.publishedDay }.map { (day, articles) -> NewsDaySection(day, articles) }
    }
}
