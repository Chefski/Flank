package com.chefski.flank.data

import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

private val combiningMarks = Regex("\\p{Mn}+")

/** The text without surrounding whitespace, or null when it is missing or nothing is left. */
fun String?.nilIfBlank(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

/** For comparing names: without case and accents. */
internal fun String.folded(): String =
    Normalizer.normalize(this, Normalizer.Form.NFD).replace(combiningMarks, "").lowercase(Locale.ROOT)

internal fun String.isSameName(other: String?): Boolean = other != null && folded() == other.folded()

/** "kay/o" → "Kay/O". */
internal fun String.capitalizedWords(): String = buildString(length) {
    var startsWord = true
    for (character in this@capitalizedWords) {
        append(if (startsWord) character.titlecaseChar() else character.lowercaseChar())
        startsWord = !character.isLetterOrDigit() && character != '\'' && character != '’'
    }
}

/** "Joined in June" for "joined in June". */
internal fun String.sentenceCase(): String = replaceFirstChar { it.titlecase(Locale.ROOT) }

/** VLR.GG's `2026/11/24` or `2026-11-24`, always Gregorian. */
internal fun parseApiDay(value: String?): LocalDate? {
    val parts = value?.trim().orEmpty().split('/', '-').mapNotNull { it.toIntOrNull() }
    if (parts.size != 3 || parts[0] <= 1900) return null
    return try {
        LocalDate.of(parts[0], parts[1], parts[2])
    } catch (_: java.time.DateTimeException) {
        null
    }
}
