package com.chefski.flank.data.facts

import android.icu.text.CompactDecimalFormat
import java.text.NumberFormat
import java.util.Locale

/** Numbers the way the user's region writes them. */
object FlankNumbers {
    fun decimal(value: Double, fractionDigits: Int, locale: Locale): String =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = fractionDigits
            maximumFractionDigits = fractionDigits
        }.format(value)

    fun whole(value: Int, locale: Locale): String = NumberFormat.getIntegerInstance(locale).format(value)

    /** "64%" for 0.64. */
    fun percent(share: Double, locale: Locale): String =
        NumberFormat.getPercentInstance(locale).apply { maximumFractionDigits = 0 }.format(share)

    /** "$2.05M" for "$2,050,375", so an amount fits a tile. Anything else stays as it is. */
    fun shortMoney(amount: String, locale: Locale): String {
        val dollars = amount.removePrefix("$").takeIf { it != amount }?.replace(",", "")?.toLongOrNull()
            ?: return amount
        val format = CompactDecimalFormat.getInstance(locale, CompactDecimalFormat.CompactStyle.SHORT)
        format.setSignificantDigitsUsed(true)
        format.minimumSignificantDigits = 1
        format.maximumSignificantDigits = 3
        return "$" + format.format(dollars)
    }
}
