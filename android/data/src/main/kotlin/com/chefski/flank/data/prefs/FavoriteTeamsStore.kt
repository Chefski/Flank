package com.chefski.flank.data.prefs

import com.chefski.flank.data.api.EpochSecondsSerializer
import com.chefski.flank.data.api.FlankJson
import com.chefski.flank.data.model.FavoriteTeam
import java.text.Collator
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/**
 * One team's favourite state as stored on disk.
 *
 * Removing a favourite keeps the record with `isFavorite == false` (a tombstone), so a copy
 * that is merged in later can tell "removed elsewhere" apart from "never seen".
 */
@Serializable
data class FavoriteTeamRecord(
    val id: Int,
    val name: String,
    val logo: String? = null,
    val isFavorite: Boolean,
    @Serializable(with = EpochSecondsSerializer::class) val updatedAt: Instant,
) {
    companion object {
        private val tombstoneLifetime: Duration = Duration.ofDays(180)

        /**
         * Merges two copies of the favourites list, keeping the newest record for each team and
         * dropping tombstones older than [tombstoneLifetime].
         */
        fun merge(
            first: List<FavoriteTeamRecord>,
            second: List<FavoriteTeamRecord>,
            now: Instant,
            tombstoneLifetime: Duration = this.tombstoneLifetime,
        ): List<FavoriteTeamRecord> {
            val newest = sortedMapOf<Int, FavoriteTeamRecord>()
            for (record in first + second) {
                val existing = newest[record.id]
                if (existing == null || existing.updatedAt < record.updatedAt) newest[record.id] = record
            }
            return newest.values.filter {
                it.isFavorite || Duration.between(it.updatedAt, now) < tombstoneLifetime
            }
        }

        /** Reads the list [FavoriteTeamsStore] saves; empty when there is none. */
        fun decode(json: String?): List<FavoriteTeamRecord> = try {
            json?.let { FlankJson.decodeFromString<List<FavoriteTeamRecord>>(it) }.orEmpty()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }

        /** The favourites among [records], sorted by name. */
        fun favorites(records: List<FavoriteTeamRecord>, locale: Locale = Locale.getDefault()): List<FavoriteTeam> {
            val byName = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
            return records.filter { it.isFavorite }
                .map { FavoriteTeam(it.id, it.name, it.logo) }
                .sortedWith { one, other -> byName.compare(one.name, other.name) }
        }
    }
}

data class FavoriteTeamsState(
    /** Sorted by name. */
    val teams: List<FavoriteTeam> = emptyList(),
) {
    val ids: Set<Int> = teams.mapTo(LinkedHashSet()) { it.id }

    fun isFavorite(teamId: Int): Boolean = teamId in ids
}

/**
 * Favourite teams, kept on this device and in its backup.
 *
 * @param onSave Gets the encoded list at launch and after every change.
 */
class FavoriteTeamsStore(
    private val store: KeyValueStore,
    private val clock: Clock = Clock.systemUTC(),
    private val onSave: (String) -> Unit = {},
) {
    private var records = FavoriteTeamRecord.merge(
        FavoriteTeamRecord.decode(store.getString(KEY)), emptyList(), clock.instant(),
    )
    private val _state = MutableStateFlow(FavoriteTeamsState(FavoriteTeamRecord.favorites(records)))
    val state: StateFlow<FavoriteTeamsState> = _state.asStateFlow()

    init {
        save(records)
    }

    fun isFavorite(teamId: Int): Boolean = state.value.isFavorite(teamId)

    fun toggle(teamId: Int, name: String, logo: String?) = setFavorite(!isFavorite(teamId), teamId, name, logo)

    @Synchronized
    fun setFavorite(isFavorite: Boolean, teamId: Int, name: String, logo: String?) {
        val existing = records.firstOrNull { it.id == teamId }
        val record = FavoriteTeamRecord(
            id = teamId,
            name = name.ifEmpty { existing?.name.orEmpty() },
            logo = logo ?: existing?.logo,
            isFavorite = isFavorite,
            updatedAt = clock.instant(),
        )
        save(FavoriteTeamRecord.merge(records.filter { it.id != teamId }, listOf(record), clock.instant()))
    }

    /**
     * Refreshes a favourite's saved name and logo when a fresher copy is on screen, so the
     * favourites list doesn't keep showing a team's old branding.
     */
    @Synchronized
    fun refreshDetails(teamId: Int, name: String, logo: String?) {
        val current = records.firstOrNull { it.id == teamId && it.isFavorite } ?: return
        val fresh = current.copy(name = name, logo = logo ?: current.logo)
        if (name.isEmpty() || fresh == current) return
        save(records.map { if (it.id == teamId) fresh.copy(updatedAt = clock.instant()) else it })
    }

    private fun save(records: List<FavoriteTeamRecord>) {
        this.records = records
        _state.value = FavoriteTeamsState(FavoriteTeamRecord.favorites(records))
        val json = FlankJson.encodeToString(records)
        if (store.getString(KEY) != json) store.putString(KEY, json)
        onSave(json)
    }

    companion object {
        const val KEY = "favoriteTeams.v1"
    }
}
