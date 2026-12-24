@file:UseSerializers(InstantSerializer::class)

package com.chefski.flank.data.model

import com.chefski.flank.data.api.InstantSerializer
import com.chefski.flank.data.api.LossyListSerializer
import com.chefski.flank.data.nilIfBlank
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * The parts of the API's match list a widget shows. Anything but the id may be missing, so an
 * API change costs a detail rather than the whole widget.
 */
@Serializable
data class WidgetMatch(
    override val id: Int,
    val status: String? = null,
    @SerialName("status_text") val statusText: String? = null,
    @SerialName("starts_at") val startsAt: Instant? = null,
    val display: DisplayTime? = null,
    val event: Event? = null,
    val teams: List<Team> = emptyList(),
) : Identifiable {
    @Serializable
    data class Team(
        val id: Int? = null,
        val name: String? = null,
        val tag: String? = null,
        val score: Int? = null,
        val image: V3Image = V3Image.Empty,
    ) {
        val displayName: String get() = name.nilIfBlank() ?: "TBD"

        fun logo(isDark: Boolean): String? {
            val candidates = if (isDark) {
                listOf(image.darkUrl, image.lightUrl, image.url)
            } else {
                listOf(image.lightUrl, image.url, image.darkUrl)
            }
            return candidates.filterNotNull()
                .map { if (it.startsWith("//")) "https:$it" else it }
                .firstOrNull { it.startsWith("https:") }
        }
    }

    @Serializable
    data class Event(
        val name: String? = null,
        val stage: String? = null,
        val series: String? = null,
    )

    @Serializable
    data class DisplayTime(
        val relative: String? = null,
    )

    val firstTeam: Team? get() = teams.getOrNull(0)
    val secondTeam: Team? get() = teams.getOrNull(1)

    val isLive: Boolean get() = status == V3MatchStatus.Live.rawValue
    val isScheduled: Boolean get() = status == V3MatchStatus.Scheduled.rawValue

    fun involvesFavorite(favorites: FavoriteTeamMatcher): Boolean =
        teams.any { favorites.matches(it.id, it.name.orEmpty()) }

    /** Skips a match that can't be read instead of failing the list. */
    internal object ListSerializer : LossyListSerializer<WidgetMatch>(serializer())
}

/** An API answer as widgets read it. */
@Serializable
internal class WidgetMatchResponse(
    @Serializable(with = WidgetMatch.ListSerializer::class)
    val data: List<WidgetMatch>,
)

/** The match lists widgets use, named as the API's `q` parameter. */
enum class WidgetMatchList(val rawValue: String) {
    Live("live_score"),
    Upcoming("upcoming"),

    /** A longer upcoming list, asked for only when no favourite is in the short one. */
    UpcomingExtended("upcoming_extended"),
}
