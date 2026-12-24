package com.chefski.flank.notify

import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import com.chefski.flank.AppGraph
import com.chefski.flank.data.api.FlankJson
import com.chefski.flank.data.api.VlrApiException
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.widget.MatchActivityAttributes
import com.chefski.flank.data.widget.MatchActivityPhase
import com.chefski.flank.data.widget.MatchActivityPlanner
import com.chefski.flank.data.widget.MatchActivityState
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** A match whose score is kept in a notification. */
@Serializable
data class Follow(
    val attributes: MatchActivityAttributes,
    val state: MatchActivityState,
    /** Of both teams, for its picture. */
    val logos: List<String?> = emptyList(),
)

/**
 * The matches someone follows. [FollowService] keeps their scores fresh while the app is closed;
 * a match page that is open passes on what it loads.
 */
class MatchFollower(private val context: Context, private val graph: AppGraph) {
    private val saved = context.getSharedPreferences("follows", Context.MODE_PRIVATE)
    private val notices = MatchNotices(context, graph)
    private val follows = MutableStateFlow(load())
    /** Matches no longer followed, whose notification stays for a while with the last word on them. */
    private val finished = HashMap<Int, Finished>()

    val followed: StateFlow<Set<Int>> =
        follows.map { it.keys }.stateIn(graph.scope, SharingStarted.Eagerly, follows.value.keys)
    val current: List<Follow> get() = follows.value.values.toList()

    /** Draws the notifications again when spoiler-free mode shows or hides their score. */
    fun start() {
        graph.spoilers.state.drop(1).onEach {
            finished.keys.forEach(::repostLastNotice)
            current.forEach { show(it) }
        }.launchIn(graph.scope)
    }

    fun isAllowed(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun canFollow(detail: V3MatchDetail, now: Instant): Boolean = MatchActivityPlanner.canFollow(detail, now)

    /** Call it while the app is on screen: only then may the service start. */
    fun follow(detail: V3MatchDetail) {
        val now = Instant.now()
        val logos = detail.teams.map { it.image.preferred(isDark = false) }
        finished -= detail.id
        val follow = Follow(MatchActivityPlanner.attributes(detail), MatchActivityPlanner.state(detail, now = now), logos)
        put(follow)
        FollowService.start(context)
        // The service shows only one itself, and the others when it has asked for their scores.
        graph.scope.launch { show(follow) }
    }

    fun unfollow(matchId: Int) {
        remove(matchId)
        notices.remove(matchId)
    }

    /** Goes on with matches followed before the app was last ended. */
    fun resume() {
        if (current.isNotEmpty()) FollowService.start(context)
    }

    /**
     * Passes a newly loaded match on to its notification, if it is followed, and lets go of it
     * once it is over.
     */
    suspend fun update(detail: V3MatchDetail, askedAt: Instant) {
        val follow = follows.value[detail.id] ?: return
        if (MatchActivityPlanner.isOvertaken(follow.state, askedAt)) return
        val fresh = follow.copy(state = MatchActivityPlanner.state(detail, follow.state, askedAt))
        put(fresh)
        if (fresh.state.knownPhase != MatchActivityPhase.Ended) return show(fresh)
        // Loads its logos, if need be.
        notices.build(fresh)
        if (follows.value[detail.id] == fresh) finish(listOf(fresh), isPaused = false)
    }

    /** Asks how the followed matches stand. */
    suspend fun refresh() {
        for (follow in current) {
            val matchId = follow.attributes.matchId
            val answer = try {
                graph.matchDetails.detail(matchId, light = true, forceRefresh = true)
            } catch (_: VlrApiException) {
                null
            }
            if (answer == null || answer.isStale) {
                // Without news for long enough, it says so.
                follows.value[matchId]?.let { show(it) }
            } else {
                update(answer.detail, answer.askedAt)
            }
        }
    }

    /** The system doesn't let the service run any longer. The last known scores stay, as such. */
    fun pause() = finish(current, isPaused = true)

    suspend fun notification(follow: Follow): Notification = notices.build(follow)

    /** Whether [matchId]'s notification stays: with its score, or as the last word on it. */
    fun isShown(matchId: Int): Boolean = matchId in follows.value || matchId in finished

    /**
     * Draws the last word on a match again: when the service has let go of it, so that it can be
     * cleared away, and when its score is to be hidden or shown.
     */
    fun repostLastNotice(matchId: Int) {
        val last = finished[matchId] ?: return
        val left = MatchActivityPlanner.lingersFor - Duration.between(last.at, Instant.now())
        when {
            left <= Duration.ZERO -> notices.remove(matchId)
            // Not if someone has already swiped it away.
            notices.isShowing(matchId) -> notices.post(matchId, notices.buildLast(last.follow, last.isPaused, left))
        }
    }

    private suspend fun show(follow: Follow) {
        val matchId = follow.attributes.matchId
        val notice = notices.build(follow)
        // Its logos can take a while to load. By now it may be let go of, or further on.
        if (follows.value[matchId] == follow) notices.post(matchId, notice)
    }

    private fun finish(done: List<Follow>, isPaused: Boolean) {
        val now = Instant.now()
        for (follow in done) {
            val matchId = follow.attributes.matchId
            finished[matchId] = Finished(follow, isPaused, now)
            notices.post(matchId, notices.buildLast(follow, isPaused, MatchActivityPlanner.lingersFor))
        }
        follows.update { all -> all - done.map { it.attributes.matchId }.toSet() }
        save()
    }

    private class Finished(val follow: Follow, val isPaused: Boolean, val at: Instant)

    private fun put(follow: Follow) {
        follows.update { it + (follow.attributes.matchId to follow) }
        save()
    }

    private fun remove(matchId: Int) {
        follows.update { it - matchId }
        save()
    }

    private fun load(): Map<Int, Follow> = saved.getString(KEY, null)
        ?.let { runCatching { FlankJson.decodeFromString<List<Follow>>(it) }.getOrNull() }.orEmpty()
        // From before the phone was off for a day.
        .filter { it.state.updatedAt > Instant.now().minus(MAXIMUM_AGE).epochSecond }
        .associateBy { it.attributes.matchId }

    private fun save() = saved.edit { putString(KEY, FlankJson.encodeToString(current)) }

    private companion object {
        const val KEY = "matches"
        val MAXIMUM_AGE: Duration = Duration.ofHours(8)
    }
}
