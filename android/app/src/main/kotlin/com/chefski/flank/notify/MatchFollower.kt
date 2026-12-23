package com.chefski.flank.notify

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import com.chefski.flank.AppGraph
import com.chefski.flank.data.model.V3MatchDetail
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class MatchFollower(private val context: Context, private val graph: AppGraph) {
    private val _followed = MutableStateFlow<Set<Int>>(emptySet())
    val followed: StateFlow<Set<Int>> = _followed

    fun isAllowed(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()
    fun canFollow(detail: V3MatchDetail, now: Instant): Boolean = false
    fun follow(detail: V3MatchDetail) {}
    fun unfollow(matchId: Int) {}
    suspend fun update(detail: V3MatchDetail, askedAt: Instant) {}
    suspend fun refresh() {}
}
