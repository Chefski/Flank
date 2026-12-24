package com.chefski.flank.data.model

/** The two lists of the Matches tab. */
enum class HomeMatchList(val rawValue: String, val title: String) {
    Upcoming("Upcoming", "Upcoming"),
    Results("Results", "Results"),
}

/** The two boards of the Rankings tab. */
enum class RankingsBoard(val title: String) {
    Teams("Teams"),
    Players("Players"),
}

/** A region VLR.GG ranks teams in. The ids are the API's. */
data class RankingsRegion(
    val id: String,
    val name: String,
    /** The circuit whose logo stands for it. */
    val circuit: String,
) {
    companion object {
        const val DEFAULT_ID = "na"

        val all = listOf(
            RankingsRegion("na", "North America", "NA"),
            RankingsRegion("eu", "Europe", "EU"),
            RankingsRegion("br", "Brazil", "AMER"),
            RankingsRegion("ap", "Asia-Pacific", "AP"),
            RankingsRegion("la-s", "LA South", "AMER"),
            RankingsRegion("kr", "Korea", "AP"),
            RankingsRegion("cn", "China", "CN"),
            RankingsRegion("gc", "Game Changers", "GC"),
            RankingsRegion("la-n", "LA North", "LA"),
            RankingsRegion("mn", "MENA", "MN"),
        )

        /** For the Settings list. */
        val sortedByName = all.sortedBy { it.name.lowercase() }

        fun named(id: String): RankingsRegion =
            all.firstOrNull { it.id == id } ?: RankingsRegion(id, id.uppercase(), "AMER")
    }
}

/** Where players compete. Raw values are the stats endpoint's `region`. */
enum class StatsRegion(val rawValue: String, val title: String) {
    All("all", "All regions"),
    Americas("americas", "Americas"),
    Emea("emea", "EMEA"),
    Pacific("pacific", "Pacific"),
    China("china", "China"),
    International("intl", "International"),
}

/** How far back stats go. Raw values are the stats endpoint's `timespan`. */
enum class StatsPeriod(val rawValue: String, val title: String) {
    Month("30", "Last 30 days"),
    TwoMonths("60", "Last 60 days"),
    ThreeMonths("90", "Last 90 days"),
    AllTime("all", "All time"),
}

/**
 * The Events tab's segments. "Ongoing" and "Upcoming" both come from VLR.GG's upcoming
 * list, which mixes the two; the live list only marks which ongoing events have a match on
 * right now.
 */
enum class EventsSegment(val title: String) {
    Ongoing("Ongoing"),
    Upcoming("Upcoming"),
    Completed("Completed"),
}

enum class TeamProfileSection(val title: String) {
    Overview("Overview"),
    Schedule("Schedule"),
    Maps("Maps"),
    Roster("Roster"),
    Transfers("Transfers"),
}
