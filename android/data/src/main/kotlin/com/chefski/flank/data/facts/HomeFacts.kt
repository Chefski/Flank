package com.chefski.flank.data.facts

import com.chefski.flank.data.model.FavoriteTeam
import com.chefski.flank.data.model.FavoriteTeamMatcher
import com.chefski.flank.data.model.HomeMatchList
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.MatchListState
import com.chefski.flank.data.store.RefreshFailure
import java.time.Duration
import java.time.Instant

/** What the lists of the Matches tab are narrowed down to. */
data class MatchFilter(
    /** Null to show every team. */
    val favorites: List<FavoriteTeam>? = null,
    val searchText: String = "",
) {
    /** Whether search or the favourites filter hides some of the loaded matches. */
    val isActive: Boolean get() = favorites != null || searchText.isNotEmpty()

    fun apply(matches: List<V3Match>): List<V3Match> {
        if (!isActive) return matches
        val matcher = favorites?.let(::FavoriteTeamMatcher)
        return matches.filter { match ->
            (matcher == null || matcher.matches(match)) && (searchText.isEmpty() || match.mentions(searchText))
        }
    }

    companion object {
        /** The favourites filter only applies while there are favourites to filter by. */
        fun of(favoritesOnly: Boolean, favorites: List<FavoriteTeam>, searchText: String): MatchFilter =
            MatchFilter(favorites.takeIf { favoritesOnly && it.isNotEmpty() }, searchText)
    }
}

/**
 * The one bold thing on the Matches tab: the live matches, or the next one to look forward to
 * when nothing is on.
 */
data class HomeLead(
    val content: Content = Content.Loading,
    /** Why live scores can't be shown at all. */
    val unavailableMessage: String? = null,
) {
    sealed interface Content {
        data class Live(val matches: List<V3Match>) : Content
        data class Next(val match: V3Match) : Content
        data object Loading : Content
        data object Nothing : Content
    }

    val isEmpty: Boolean get() = content == Content.Nothing && unavailableMessage == null

    /**
     * What the space is used for, so a new score doesn't count as a new card. Animate only when
     * this changes.
     */
    val stage: String
        get() = when (content) {
            is Content.Live -> if (content.matches.size > 1) "deck" else "live"
            is Content.Next -> "next ${content.match.id}"
            Content.Loading -> "loading"
            Content.Nothing -> "nothing"
        } + if (unavailableMessage == null) "" else ", unavailable"

    companion object {
        fun of(
            live: MatchListState,
            upcoming: MatchListState,
            results: MatchListState,
            shownList: HomeMatchList,
            favorites: List<FavoriteTeam>,
            filtersFavorites: Boolean,
            now: Instant,
        ): HomeLead {
            // Only a first load that can still end in a card holds a place for one.
            val isWaiting = live.loadState.isFirstLoad ||
                (upcoming.matches.isEmpty() && upcoming.loadState.isFirstLoad)
            val content = if (live.matches.isNotEmpty()) {
                Content.Live(live.matches)
            } else {
                next(upcoming.matches, favorites, filtersFavorites, now)?.let(Content::Next)
                    ?: if (isWaiting) Content.Loading else Content.Nothing
            }
            // Left out while the list below failed too: it says the same, and its retry covers both.
            val below = if (shownList == HomeMatchList.Upcoming) upcoming else results
            val failure = live.loadState as? ListLoadState.Failed
            return HomeLead(
                content = content,
                unavailableMessage = failure?.message?.takeIf { live.matches.isEmpty() && !below.loadState.isFailed },
            )
        }

        /** Set while the live scores on screen are saved ones, because refreshing them failed. */
        fun savedNotice(live: MatchListState): RefreshFailure? =
            (live.loadState as? ListLoadState.ShowingSaved)
                ?.takeIf { live.matches.isNotEmpty() }
                ?.let { RefreshFailure(it.message, it.isOffline) }

        /** The match to look forward to: a favourite team's next one, or else the first of all. */
        private fun next(
            upcoming: List<V3Match>,
            favorites: List<FavoriteTeam>,
            filtersFavorites: Boolean,
            now: Instant,
        ): V3Match? {
            // A match that should have begun stays a while, until the live list picks it up.
            val earliest = now.minus(Duration.ofMinutes(15))
            val ahead = upcoming.filter {
                it.status == V3MatchStatus.Scheduled && it.startsAt != null && it.startsAt > earliest
            }
            val matcher = FavoriteTeamMatcher(favorites)
            val favorite = ahead.firstOrNull { matcher.matches(it) }
            return favorite ?: ahead.firstOrNull().takeUnless { filtersFavorites }
        }
    }
}
