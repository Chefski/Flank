@file:UseSerializers(InstantSerializer::class)

package com.chefski.flank.data.model

import com.chefski.flank.data.api.InstantSerializer
import com.chefski.flank.data.api.RawValued
import com.chefski.flank.data.api.UnknownCaseSerializer
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/** The `q` filter of `GET /v3/matches`. */
enum class V3MatchQuery(val rawValue: String) {
    Upcoming("upcoming"),
    UpcomingExtended("upcoming_extended"),
    LiveScore("live_score"),
    Results("results"),
    Event("event"),
}

@Serializable
data class V3MatchListMeta(
    val source: String? = null,
    // Kept as a string: the app never reads it, and a new query name must not break list decoding.
    val query: String? = null,
    @SerialName("page_range") val pageRange: String? = null,
    @SerialName("total_pages_requested") val totalPagesRequested: Int? = null,
    @SerialName("successful_pages") val successfulPages: Int? = null,
    @SerialName("failed_pages") val failedPages: List<Int> = emptyList(),
    @SerialName("event_id") val eventId: Int? = null,
)

@Serializable(with = V3MatchStatus.Serializer::class)
enum class V3MatchStatus(override val rawValue: String, val displayName: String) : RawValued {
    Scheduled("scheduled", "Scheduled"),
    Live("live", "Live"),
    Completed("completed", "Completed"),
    Unknown("unknown", "Status unavailable"),
    ;

    internal object Serializer : UnknownCaseSerializer<V3MatchStatus>(entries, Unknown)
}

@Serializable(with = V3MatchSource.Serializer::class)
enum class V3MatchSource(override val rawValue: String) : RawValued {
    Upcoming("upcoming"),
    Live("live"),
    Matches("matches"),
    Results("results"),
    Event("event"),
    Team("team"),
    Player("player"),
    Unknown("unknown"),
    ;

    internal object Serializer : UnknownCaseSerializer<V3MatchSource>(entries, Unknown)
}

@Serializable
data class V3DisplayTime(
    val date: String? = null,
    val time: String? = null,
    val relative: String? = null,
)

@Serializable
data class V3Match(
    override val id: Int,
    @SerialName("stats_id") val statsId: Int? = null,
    val source: V3MatchSource,
    val url: String,
    val status: V3MatchStatus,
    @SerialName("status_text") val statusText: String? = null,
    @SerialName("starts_at") val startsAt: Instant? = null,
    val display: V3DisplayTime = V3DisplayTime(),
    val event: V3EventRef,
    val teams: List<V3TeamRef> = emptyList(),
    val note: String? = null,
    val page: Int? = null,
) : Identifiable {
    val firstTeam: V3TeamRef? get() = teams.getOrNull(0)
    val secondTeam: V3TeamRef? get() = teams.getOrNull(1)
}
