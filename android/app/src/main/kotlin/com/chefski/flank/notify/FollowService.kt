package com.chefski.flank.notify

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.chefski.flank.R
import com.chefski.flank.data.widget.MatchActivityPhase
import com.chefski.flank.graph
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Keeps the scores of followed matches fresh while the app is closed, and ends with the last one. */
class FollowService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** Ends the wait between two refreshes. */
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var isPolling = false
    /** The match whose notification keeps the service running. */
    private var shownId: Int? = null

    private val screenOn = object : BroadcastReceiver() {
        // The phone sleeps between refreshes. Whoever picks it up wants the score as it is now.
        override fun onReceive(context: Context, intent: Intent) {
            wake.trySend(Unit)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(this, screenOn, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED)
        graph.follows.followed.onEach { stayOrLeave() }.launchIn(scope)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Has to be up within seconds, before anything is known.
        if (shownId == null) stand(PLACEHOLDER, placeholder())
        scope.launch { stayOrLeave() }
        if (!isPolling) {
            isPolling = true
            scope.launch { poll() }
        }
        return START_STICKY
    }

    /**
     * After six hours in a day, the longest Android lets this kind of service run. It has seconds
     * to stop, so nothing here may wait.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        graph.follows.pause()
        leave()
    }

    override fun onDestroy() {
        unregisterReceiver(screenOn)
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun poll() {
        while (graph.follows.current.isNotEmpty()) {
            graph.follows.refresh()
            val isOnlyWaiting = graph.follows.current.all { it.state.knownPhase == MatchActivityPhase.Scheduled }
            // The API's edge cache holds live scores for 30 s, so asking at that rate adds no
            // load on vlr.gg.
            withTimeoutOrNull(if (isOnlyWaiting) 2.minutes else 30.seconds) { wake.receive() }
        }
    }

    /** Stands on the notification of a followed match, or ends without one. */
    private suspend fun stayOrLeave() {
        while (true) {
            val follows = graph.follows.current
            if (follows.isEmpty()) return leave()
            // A match that is over will do too. Letting go of it would take its final score away.
            if (shownId?.let(graph.follows::isShown) == true) return
            val follow = follows.first()
            val notification = graph.follows.notification(follow)
            // Loading its logos can take long enough for it to be let go of.
            if (follow in graph.follows.current) return stand(follow.attributes.matchId, notification)
        }
    }

    private fun leave() {
        val lastId = shownId?.takeIf(graph.follows::isShown)
        ServiceCompat.stopForeground(this, if (lastId != null) ServiceCompat.STOP_FOREGROUND_DETACH else ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (lastId != null) graph.follows.repostLastNotice(lastId)
        stopSelf()
    }

    /** The system takes away the notification the service stood on before. */
    private fun stand(id: Int, notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        try {
            ServiceCompat.startForeground(this, id, notification, type)
            shownId = id
        } catch (error: IllegalStateException) {
            // Started again by the system while the app is closed, which it may not always do.
            if (!error.isNotAllowedNow) throw error
            stopSelf()
        }
    }

    private fun placeholder() = NotificationCompat.Builder(this, Channels.live(this))
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle("Following your match")
        .setSilent(true)
        .build()

    companion object {
        /** Not the id of any match. */
        private const val PLACEHOLDER = 1

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, FollowService::class.java))
            } catch (error: IllegalStateException) {
                // The app left the screen in the meantime. It starts when it is opened again.
                if (!error.isNotAllowedNow) throw error
            }
        }

        private val IllegalStateException.isNotAllowedNow: Boolean
            get() = Build.VERSION.SDK_INT >= 31 && this is ForegroundServiceStartNotAllowedException
    }
}
