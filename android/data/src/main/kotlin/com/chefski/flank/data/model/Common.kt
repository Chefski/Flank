package com.chefski.flank.data.model

import com.chefski.flank.data.api.preferredLogo
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Something a list can tell apart from its neighbours. */
interface Identifiable {
    val id: Any
}

@Serializable
data class V3Response<Value, Metadata>(
    @SerialName("api_version") val apiVersion: String = "",
    val data: Value,
    val meta: Metadata,
)

@Serializable
data class V3EntityMeta(
    val source: String? = null,
    val id: Int,
)

@Serializable
data class V3PageMeta(
    val source: String? = null,
    val page: Int,
    @SerialName("total_pages") val totalPages: Int? = null,
    @SerialName("has_previous") val hasPrevious: Boolean? = null,
    @SerialName("has_next") val hasNext: Boolean? = null,
)

@Serializable
data class V3Image(
    val url: String? = null,
    @SerialName("light_url") val lightUrl: String? = null,
    @SerialName("dark_url") val darkUrl: String? = null,
) {
    fun preferred(isDark: Boolean): String? = preferredLogo(url, lightUrl, darkUrl, isDark)

    companion object {
        val Empty = V3Image()
    }
}

@Serializable
data class V3EventRef(
    val id: Int? = null,
    val name: String,
    val stage: String? = null,
    @SerialName("stage_slug") val stageSlug: String? = null,
    val series: String? = null,
    val url: String? = null,
    val image: V3Image = V3Image.Empty,
)

@Serializable
data class V3TeamRef(
    val id: Int? = null,
    val name: String,
    val tag: String? = null,
    @SerialName("country_code") val countryCode: String? = null,
    val region: String? = null,
    val url: String? = null,
    val image: V3Image = V3Image.Empty,
    val score: Int? = null,
    @SerialName("is_winner") val isWinner: Boolean = false,
) {
    /** The same team with nothing said about how the match went. */
    val withoutResult: V3TeamRef get() = copy(score = null, isWinner = false)
}

@Serializable
data class V3PlayerRef(
    val id: Int? = null,
    val name: String,
    val url: String? = null,
) {
    val identityKey: String get() = id?.toString() ?: url ?: name
}
