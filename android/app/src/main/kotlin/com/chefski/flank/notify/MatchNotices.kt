package com.chefski.flank.notify

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.createBitmap
import com.chefski.flank.AppGraph
import com.chefski.flank.R
import com.chefski.flank.data.facts.inEnglish
import com.chefski.flank.data.widget.FollowedMatch
import com.chefski.flank.data.widget.MatchActivityMap
import com.chefski.flank.data.widget.MatchActivityMapStatus
import com.chefski.flank.data.widget.MatchActivityPhase
import com.chefski.flank.data.widget.MatchActivityPlanner
import com.chefski.flank.graph
import com.chefski.flank.platform.loadLogo
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * The notification of a followed match: who plays, the score, and how the maps went. Newer
 * versions of Android also show it as a Live Update on the lock screen and in the status bar.
 */
class MatchNotices(private val context: Context, private val graph: AppGraph) {
    private val manager = NotificationManagerCompat.from(context)
    private val pictures = HashMap<Int, Bitmap?>()

    fun post(matchId: Int, notification: Notification) {
        if (manager.areNotificationsEnabled()) {
            @Suppress("MissingPermission")
            manager.notify(matchId, notification)
        }
    }

    fun remove(matchId: Int) = manager.cancel(matchId)

    fun isShowing(matchId: Int): Boolean = manager.activeNotifications.any { it.id == matchId && it.tag == null }

    suspend fun build(follow: Follow): Notification = build(follow, picture(follow))

    /**
     * For a match that isn't followed any longer. Doesn't wait for logos: they are there or not.
     *
     * @param left How long it stays.
     */
    fun buildLast(follow: Follow, isPaused: Boolean, left: Duration): Notification =
        build(follow, pictures[follow.attributes.matchId], isPaused, left)

    private fun build(follow: Follow, picture: Bitmap?, isPaused: Boolean = false, left: Duration? = null): Notification {
        val matchId = follow.attributes.matchId
        val match = FollowedMatch.of(
            follow.attributes, follow.state,
            hidesScore = graph.spoilers.state.value.hidesResult(matchId),
            now = Instant.now(), ZoneId.systemDefault(), context.resources.configuration.locales[0].inEnglish, DateFormat.is24HourFormat(context),
        )
        val teams = match.attributes.teams
        val score = match.score
        val status = listOfNotNull(
            if (isPaused && !match.isStale) "Updates paused" else match.status,
            "Score hidden".takeIf { match.isScoreHidden },
        ).joinToString(" · ")
        val maps = match.maps.joinToString("  ·  ") { it.words }

        val builder = NotificationCompat.Builder(context, Channels.live(context))
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.brand))
            .setContentTitle(
                if (score == null) "${teams[0].name} vs ${teams[1].name}"
                else "${teams[0].name} ${score.first}–${score.second} ${teams[1].name}",
            )
            .setContentText(listOf(status, maps).filter(String::isNotEmpty).joinToString("  ·  "))
            .setSubText(match.attributes.eventName)
            .setLargeIcon(picture)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openMatch(context, matchId))
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setLocalOnly(false)
        if (left != null) return builder.setAutoCancel(true).setTimeoutAfter(left.toMillis()).build()
        builder
            .setOngoing(true)
            .setRequestPromotedOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            // Swiped away counts as a no.
            .setDeleteIntent(UnfollowReceiver.intent(context, matchId))
            .addAction(0, "Stop following", UnfollowReceiver.intent(context, matchId))
        if (score != null) builder.setShortCriticalText("${score.first}–${score.second}")
        if (match.maps.isEmpty()) return builder.build()
        if (Build.VERSION.SDK_INT >= 36) builder.setStyle(progress(match)) else {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText("$status\n${match.maps.joinToString("\n") { it.words }}"))
        }
        return builder.build()
    }

    /** The series from left to right, a piece for each map in the colour of who won it. */
    private fun progress(match: FollowedMatch): NotificationCompat.ProgressStyle {
        var done = 0
        val pieces = match.maps.map { map ->
            val rounds = map.rounds
            val color = when (map.knownStatus) {
                MatchActivityMapStatus.Played -> {
                    done += Piece
                    if (rounds != null && rounds.first < rounds.second) SecondTint else FirstTint
                }
                MatchActivityMapStatus.Live -> {
                    // Thirteen rounds win a map, unless it goes to overtime.
                    done += rounds?.let { Piece * maxOf(it.first, it.second) / 13 }?.coerceAtMost(Piece - 5) ?: 0
                    LiveTint
                }
                else -> Color.GRAY
            }
            NotificationCompat.ProgressStyle.Segment(Piece).setColor(color)
        }
        return NotificationCompat.ProgressStyle().setProgressSegments(pieces).setProgress(done).setStyledByProgress(true)
    }

    private val MatchActivityMap.words: String
        get() {
            val rounds = rounds
            return when {
                rounds != null -> "$name ${rounds.first}–${rounds.second}"
                knownStatus == MatchActivityMapStatus.Skipped -> "$name not played"
                else -> "$name next"
            }
        }

    /** Both logos side by side. Loaded once: they don't change during a match. */
    private suspend fun picture(follow: Follow): Bitmap? = pictures.getOrPut(follow.attributes.matchId) {
        val logos = follow.logos.map { loadLogo(context, graph.images, it) }
        if (logos.all { it == null }) return@getOrPut null
        createBitmap(256, 256).also { pair ->
            val canvas = Canvas(pair)
            val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            val smooth = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            logos.forEachIndexed { index, logo ->
                val centre = if (index == 0) 84f else 172f
                canvas.drawCircle(centre, centre, 84f, plate)
                if (logo != null) canvas.drawBitmap(logo, null, RectF(centre - 54, centre - 54, centre + 54, centre + 54), smooth)
            }
        }
    }

    private companion object {
        const val Piece = 100
        const val FirstTint = 0xFF00798C.toInt()
        const val SecondTint = 0xFFBF4700.toInt()
        const val LiveTint = 0xFFF5303D.toInt()
    }
}

/** Lets go of a match from its notification. */
class UnfollowReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val matchId = intent.getIntExtra(MATCH, 0)
        if (matchId > 0) context.graph.follows.unfollow(matchId)
    }

    companion object {
        private const val MATCH = "match"

        fun intent(context: Context, matchId: Int): PendingIntent = PendingIntent.getBroadcast(
            context,
            matchId,
            Intent(context, UnfollowReceiver::class.java).setAction("unfollow-$matchId").putExtra(MATCH, matchId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
