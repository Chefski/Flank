package com.chefski.flank.nav

import kotlinx.serialization.Serializable

/** A page that rows, notifications and widgets lead to. Small, because it is saved with the app's state. */
@Serializable
sealed interface Page {
    /** Tells pages apart, whatever they were opened with. */
    val id: String

    @Serializable
    data class Match(val matchId: Int) : Page {
        override val id get() = "match-$matchId"
    }

    /** The round-by-round replay of one map, opened at a round or at the first one. */
    @Serializable
    data class Replay(val matchId: Int, val gameId: Int, val round: Int? = null) : Page {
        override val id get() = "replay-$matchId-$gameId"
    }

    @Serializable
    data class Event(val eventId: Int, val name: String, val logo: String? = null) : Page {
        override val id get() = "event-$eventId"
    }

    @Serializable
    data class Team(val teamId: Int, val name: String, val logo: String? = null) : Page {
        override val id get() = "team-$teamId"
    }

    /** A ranked team, whose id is looked up when it opens where the rankings came without. */
    @Serializable
    data class RankedTeam(val name: String, val logo: String?, val country: String?, val rank: String?) : Page {
        override val id get() = "ranked-$name"
    }

    @Serializable
    data class Player(val playerId: Int, val name: String) : Page {
        override val id get() = "player-$playerId"
    }

    @Serializable
    data class Article(val articleId: Int) : Page {
        override val id get() = "article-$articleId"
    }

    @Serializable
    data object Settings : Page {
        override val id get() = "settings"
    }
}
