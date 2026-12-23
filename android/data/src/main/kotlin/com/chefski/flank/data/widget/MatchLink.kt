package com.chefski.flank.data.widget

/** The link a widget or a notification opens the app with. */
object MatchLink {
    const val SCHEME = "flank"
    const val HOST = "match"

    private val pattern = Regex("$SCHEME://$HOST/([0-9]+)/?", RegexOption.IGNORE_CASE)

    fun url(matchId: Int): String = "$SCHEME://$HOST/$matchId"

    /** Null for anything but a match link. */
    fun matchId(url: String?): Int? =
        url?.let(pattern::matchEntire)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
}
