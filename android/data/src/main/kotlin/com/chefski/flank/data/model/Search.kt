package com.chefski.flank.data.model

import com.chefski.flank.data.api.pageUrl
import com.chefski.flank.data.nilIfBlank
import kotlinx.serialization.Serializable

/** `data` of `GET /v2/search?q=`: `{ "status": 200, "segments": { "query", "results" } }`. */
@Serializable
data class V2SearchPayload(
    val segments: Segments,
) {
    @Serializable
    data class Segments(
        val query: String? = null,
        val results: V2SearchResults,
    )
}

@Serializable
data class V2SearchResults(
    val players: List<V2SearchItem> = emptyList(),
    val teams: List<V2SearchItem> = emptyList(),
    val events: List<V2SearchItem> = emptyList(),
) {
    val isEmpty: Boolean get() = players.isEmpty() && teams.isEmpty() && events.isEmpty()
}

/**
 * One VLR.GG search hit. The scraper sends every field as a string; [id] is the numeric
 * VLR.GG id and [tag] is inline title text such as "(inactive )".
 */
@Serializable
data class V2SearchItem(
    val id: String,
    val name: String,
    val img: String? = null,
    val description: String? = null,
    val tag: String? = null,
    /** Event hits only: `"event"` or `"series"`. Older servers leave it out. */
    val type: String? = null,
    /** Event hits only: the hit's absolute VLR.GG URL. Older servers leave it out. */
    val url: String? = null,
)

enum class SearchCategory(val rawValue: String, val title: String) {
    Teams("teams", "Teams"),
    Players("players", "Players"),
    Events("events", "Events"),
    Matches("matches", "Matches"),
}

/**
 * What an Events hit points at. Series (e.g. "Champions Tour") have no event page in the
 * app, so they open on VLR.GG.
 */
enum class SearchEventKind {
    Event,
    Series,

    /** A type this version doesn't know; opened on VLR.GG when it has a URL. */
    Other,
    ;

    companion object {
        /** Older servers send no type; all their event hits were events. */
        fun of(type: String?): SearchEventKind = when (type.nilIfBlank()?.lowercase()) {
            null, "event" -> Event
            "series" -> Series
            else -> Other
        }
    }
}

/** A team, player or event hit, cleaned up for display. */
data class SearchEntity(
    val category: SearchCategory,
    val vlrId: Int,
    val name: String,
    val subtitle: String? = null,
    val image: String? = null,
    val isInactive: Boolean = false,
    /** For events; [SearchEventKind.Event] for the other categories. */
    val eventKind: SearchEventKind = SearchEventKind.Event,
    /** The hit's VLR.GG page, when the API sent one. */
    val url: String? = null,
) : Identifiable {
    // An event and a series can share a numeric ID, so the kind is part of it.
    override val id: String get() = "${category.rawValue}-$eventKind-$vlrId"

    /** Whether the hit opens the in-app event page rather than VLR.GG. */
    val opensEventDetail: Boolean get() = category == SearchCategory.Events && eventKind == SearchEventKind.Event

    companion object {
        /**
         * VLR.GG's generic team logo and player silhouette; rows show their own placeholder
         * instead.
         */
        val placeholderImagePaths = listOf("/img/vlr/tmp/vlr.png", "/img/base/ph/sil.png")

        /** Null when the hit has no usable numeric id, since it can't be opened. */
        fun of(item: V2SearchItem, category: SearchCategory): SearchEntity? {
            val vlrId = item.id.trim().toIntOrNull()?.takeIf { it > 0 } ?: return null
            val tag = item.tag?.trim().orEmpty()
            // The scraper reads the title's full text, so the tag span is appended to the name.
            val name = item.name.trim().removeSuffix(tag).nilIfBlank() ?: return null
            val eventKind =
                if (category == SearchCategory.Events) SearchEventKind.of(item.type) else SearchEventKind.Event
            val url = pageUrl(item.url)
            // A series or unknown hit can only open on VLR.GG, so it needs a URL.
            if (eventKind != SearchEventKind.Event && url == null) return null
            return SearchEntity(
                category = category,
                vlrId = vlrId,
                name = name,
                subtitle = item.description.nilIfBlank(),
                image = item.img.nilIfBlank()?.takeUnless { image -> placeholderImagePaths.any(image::endsWith) },
                isInactive = tag.contains("inactive", ignoreCase = true),
                eventKind = eventKind,
                url = url,
            )
        }
    }
}

data class SearchSection(
    val category: SearchCategory,
    val rows: Rows,
) {
    sealed interface Rows {
        data class Entities(val entities: List<SearchEntity>) : Rows
        data class Matches(val matches: List<V3Match>) : Rows
    }

    val count: Int
        get() = when (rows) {
            is Rows.Entities -> rows.entities.size
            is Rows.Matches -> rows.matches.size
        }
}

/** An event offered on the empty Search screen. */
data class SearchSuggestedEvent(
    override val id: Int,
    val name: String,
    val image: V3Image,
    val detail: String?,
    val isLive: Boolean,
) : Identifiable

/** A page that rows lead to. */
sealed interface FlankPage {
    data class Match(val id: Int) : FlankPage
    data class Event(val id: Int) : FlankPage
    data class Team(val id: Int) : FlankPage
    data class Player(val id: Int) : FlankPage
    data class Article(val id: Int) : FlankPage
}

/** Where a search row or suggestion leads. */
sealed interface SearchDestination {
    data class Team(val id: Int, val name: String, val logo: String?) : SearchDestination
    data class Player(val id: Int, val name: String) : SearchDestination
    data class Event(val id: Int, val name: String, val logo: String?) : SearchDestination
    data class Match(val match: V3Match) : SearchDestination

    /** A ranked team, whose VLR.GG id is looked up when it opens if the ranking has none. */
    data class RankedTeam(val team: Rankings) : SearchDestination

    /** What the screen it opens calls itself. */
    val page: FlankPage?
        get() = when (this) {
            is Team -> FlankPage.Team(id)
            is Player -> FlankPage.Player(id)
            is Event -> FlankPage.Event(id)
            is Match -> FlankPage.Match(match.id)
            is RankedTeam -> team.teamId?.let(FlankPage::Team)
        }

    companion object {
        /** Null for hits that open outside the app. */
        fun of(entity: SearchEntity): SearchDestination? = when (entity.category) {
            SearchCategory.Teams -> Team(entity.vlrId, entity.name, entity.image)
            SearchCategory.Players -> Player(entity.vlrId, entity.name)
            SearchCategory.Events ->
                if (entity.opensEventDetail) Event(entity.vlrId, entity.name, entity.image) else null
            SearchCategory.Matches -> null
        }
    }
}
