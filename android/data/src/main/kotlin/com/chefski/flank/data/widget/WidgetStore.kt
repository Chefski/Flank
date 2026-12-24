package com.chefski.flank.data.widget

import com.chefski.flank.data.api.FlankJson
import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.api.VlrApiException
import com.chefski.flank.data.model.FavoriteTeam
import com.chefski.flank.data.model.WidgetMatch
import com.chefski.flank.data.model.WidgetMatchList
import com.chefski.flank.data.store.ListCache
import com.chefski.flank.data.store.readJson
import com.chefski.flank.data.store.writeText
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The match lists widgets start from. The app leaves the ones it loads; the widgets fetch for
 * themselves when it is their turn to refresh.
 */
class WidgetStore(
    private val directory: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val lock = Any()

    suspend fun snapshot(list: WidgetMatchList): WidgetSnapshot? = withContext(dispatcher) { read(list) }

    /** The saved upcoming matches, from the longer list when only that has one of a favourite team. */
    suspend fun upcoming(favorites: List<FavoriteTeam>, now: Instant): WidgetSnapshot? = withContext(dispatcher) {
        val short = read(WidgetMatchList.Upcoming)
        if (favorites.isEmpty() || (short != null && MatchWidgetPicker.hasFavorite(short, favorites, now))) return@withContext short
        read(WidgetMatchList.UpcomingExtended)?.takeIf { MatchWidgetPicker.hasFavorite(it, favorites, now) } ?: short
    }

    /** Returns whether it was saved. Never replaces a newer list. */
    suspend fun save(snapshot: WidgetSnapshot, list: WidgetMatchList): Boolean =
        withContext(dispatcher) { write(snapshot, list) }

    /**
     * Keeps a match list that `ListCache` saved; pass this on from its `onSave`.
     *
     * @return Whether widgets have something new to show.
     */
    fun saveList(json: String, key: String, fetchedAt: Instant): Boolean {
        val list = WidgetMatchList.entries.firstOrNull { ListCache.matchesKey(it.rawValue) == key } ?: return false
        val matches = try {
            FlankJson.decodeFromString(WidgetMatch.ListSerializer, json)
        } catch (_: IllegalArgumentException) {
            return false
        }
        return write(WidgetSnapshot(fetchedAt, matches), list)
    }

    private fun read(list: WidgetMatchList): WidgetSnapshot? = readJson(file(list), WidgetSnapshot.serializer())

    private fun write(snapshot: WidgetSnapshot, list: WidgetMatchList): Boolean = synchronized(lock) {
        val saved = read(list)
        if (saved != null && saved.fetchedAt > snapshot.fetchedAt) return false
        writeText(file(list), FlankJson.encodeToString(snapshot))
    }

    private fun file(list: WidgetMatchList) = File(directory, "${list.rawValue}.json")
}

/** Loads match lists, sharing one request between widgets that refresh together. */
class WidgetMatchLoader(
    private val client: VlrApiClient,
    private val store: WidgetStore,
    private val clock: Clock = Clock.systemUTC(),
) {
    data class Result(
        /** The fetched list, or the last saved one when the request failed. */
        val snapshot: WidgetSnapshot?,
        val failed: Boolean,
    )

    private val locks = WidgetMatchList.entries.associateWith { Mutex() }

    /**
     * The upcoming matches, from the longer list when that is what it takes to find a favourite
     * team's.
     */
    suspend fun loadUpcoming(favorites: List<FavoriteTeam>): Result {
        val short = load(WidgetMatchList.Upcoming)
        val now = clock.instant()
        if (favorites.isEmpty() || short.snapshot == null ||
            MatchWidgetPicker.hasFavorite(short.snapshot, favorites, now)
        ) {
            return short
        }
        // After a failure only look at the saved copy: a second timeout could use up the time
        // the system gives a widget to refresh.
        val failed = short.failed || load(WidgetMatchList.UpcomingExtended).failed
        return Result(store.upcoming(favorites, now), failed)
    }

    // Whoever comes second finds what the first one has just saved.
    suspend fun load(list: WidgetMatchList): Result = locks.getValue(list).withLock {
        val saved = store.snapshot(list)
        val now = clock.instant()
        if (saved != null && saved.fetchedAt <= now && Duration.between(saved.fetchedAt, now) < freshness) {
            return Result(saved, failed = false)
        }
        val answer = try {
            client.fetchWidgetMatches(list)
        } catch (_: VlrApiException) {
            return Result(saved, failed = true)
        }
        if (answer.isStale) return Result(saved, failed = true)
        val snapshot = WidgetSnapshot(clock.instant(), answer.value)
        store.save(snapshot, list)
        return Result(snapshot, failed = false)
    }

    private companion object {
        /** A list this recent, from the app or another widget, isn't asked for again. */
        val freshness: Duration = Duration.ofMinutes(2)
    }
}
