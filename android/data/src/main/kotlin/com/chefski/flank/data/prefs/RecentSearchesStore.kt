package com.chefski.flank.data.prefs

import com.chefski.flank.data.facts.SearchQuery

/** The last few submitted or opened searches, newest first. */
class RecentSearchesStore(private val store: KeyValueStore) {
    fun load(): List<String> = store.getList<String>(KEY).take(LIMIT)

    /** Moves [query] to the front, dropping case-insensitive duplicates and the oldest past the limit. */
    fun record(query: String): List<String> {
        val normalized = SearchQuery.normalized(query)
        if (normalized.length < SearchQuery.MINIMUM_LENGTH) return load()
        val others = load().filterNot { it.equals(normalized, ignoreCase = true) }
        return save((listOf(normalized) + others).take(LIMIT))
    }

    fun remove(query: String): List<String> = save(load().filter { it != query })

    fun clear() = store.remove(KEY)

    private fun save(searches: List<String>): List<String> {
        store.putList(KEY, searches)
        return searches
    }

    companion object {
        const val KEY = "recentSearches"
        const val LIMIT = 8
    }
}
