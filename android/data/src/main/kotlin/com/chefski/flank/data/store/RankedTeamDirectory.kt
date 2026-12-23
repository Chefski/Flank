package com.chefski.flank.data.store

import com.chefski.flank.data.api.FlankJson
import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.folded
import com.chefski.flank.data.model.SearchCategory
import com.chefski.flank.data.model.SearchEntity
import com.chefski.flank.data.model.V2SearchResults
import com.chefski.flank.data.prefs.KeyValueStore

/**
 * Finds the VLR.GG id of a ranked team when the rankings endpoint didn't send it, so a ranking
 * row can open the full team profile.
 *
 * Looks the name up with the search endpoint once, then remembers the answer on this device,
 * so reopening a team costs no request.
 */
class RankedTeamDirectory(
    private val client: VlrApiClient,
    private val preferences: KeyValueStore,
) {
    fun cachedId(name: String): Int? = savedIds()[key(name)]

    /** The team's id, or null when search has no team by that name. */
    suspend fun resolveId(name: String): Int? {
        cachedId(name)?.let { return it }
        val id = bestTeamId(name, client.search(name)) ?: return null
        val ids = savedIds() + (key(name) to id)
        preferences.putString(KEY, FlankJson.encodeToString(ids))
        return id
    }

    private fun savedIds(): Map<String, Int> = try {
        preferences.getString(KEY)?.let { FlankJson.decodeFromString<Map<String, Int>>(it) }.orEmpty()
    } catch (_: IllegalArgumentException) {
        emptyMap()
    }

    companion object {
        /** v2: v1 could hold guesses from a single non-matching search hit. */
        const val KEY = "rankedTeamIDs.v2"

        /**
         * The one hit whose name equals [name] (ignoring case and accents), preferring active
         * teams. Null rather than a guess when no hit matches exactly or several teams share
         * the name, so a ranking never opens (and caches) the wrong team.
         */
        fun bestTeamId(name: String, results: V2SearchResults): Int? {
            val target = key(name)
            val exact = results.teams
                .mapNotNull { SearchEntity.of(it, SearchCategory.Teams) }
                .filter { key(it.name) == target }
            val pool = exact.filter { !it.isInactive }.ifEmpty { exact }
            return pool.singleOrNull()?.vlrId
        }

        private fun key(name: String): String = name.trim().folded()
    }
}
