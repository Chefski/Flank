@file:UseSerializers(InstantSerializer::class)

package com.chefski.flank.data.model

import com.chefski.flank.data.api.InstantSerializer
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.parseApiDay
import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

@Serializable
data class V3NewsSummary(
    override val id: Int,
    val slug: String,
    val title: String,
    val description: String? = null,
    @SerialName("published_date") val publishedDate: String? = null,
    @SerialName("author_handle") val authorHandle: String? = null,
    @SerialName("region_code") val regionCode: String? = null,
    val url: String,
) : Identifiable {
    /** The day it was published, from a bare `YYYY-MM-DD`. */
    val publishedDay: LocalDate? get() = parseApiDay(publishedDate)
}

@Serializable
data class V3NewsAuthor(
    val name: String,
    val handle: String? = null,
    val url: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
)

@Serializable
data class V3ContentLink(
    val text: String? = null,
    val url: String,
)

@Serializable
data class V3ContentMedia(
    val type: String,
    val url: String,
    val alt: String? = null,
)

@Serializable
data class V3ArticleContent(
    val html: String = "",
    val text: String = "",
    val links: List<V3ContentLink> = emptyList(),
    val media: List<V3ContentMedia> = emptyList(),
) {
    val hasReadableBody: Boolean get() = text.nilIfBlank() != null
}

@Serializable
data class V3NewsArticle(
    override val id: Int,
    val slug: String,
    val url: String,
    val title: String,
    val description: String? = null,
    @SerialName("published_at") val publishedAt: Instant? = null,
    @SerialName("relative_time") val relativeTime: String? = null,
    val author: V3NewsAuthor,
    val event: V3EventRef? = null,
    val content: V3ArticleContent,
    @SerialName("comments_url") val commentsUrl: String = "",
) : Identifiable
