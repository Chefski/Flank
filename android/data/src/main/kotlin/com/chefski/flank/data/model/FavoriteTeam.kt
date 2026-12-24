package com.chefski.flank.data.model

/** A team the user has favourited. */
data class FavoriteTeam(
    override val id: Int,
    val name: String,
    val logo: String?,
) : Identifiable

/**
 * The one rule for whether a team in a match is a favourite: its id decides, and a team the
 * API sent without an id falls back to its name.
 */
class FavoriteTeamMatcher(favorites: List<FavoriteTeam>) {
    private val ids = favorites.mapTo(HashSet()) { it.id }
    private val names = favorites.mapTo(HashSet()) { normalized(it.name) } - ""

    fun matches(id: Int?, name: String): Boolean = if (id != null) id in ids else normalized(name) in names

    fun matches(match: V3Match): Boolean = match.teams.any { matches(it.id, it.name) }

    private fun normalized(name: String): String = name.trim().lowercase()
}
