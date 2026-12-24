package com.chefski.flank.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.chefski.flank.AppGraph
import com.chefski.flank.MainActivity
import com.chefski.flank.R
import com.chefski.flank.data.api.FlankJson
import com.chefski.flank.data.api.VlrApiException
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchQuery
import com.chefski.flank.data.reminders.MatchReminder
import com.chefski.flank.data.reminders.MatchReminderCandidate
import com.chefski.flank.data.reminders.MatchReminderPlanner
import com.chefski.flank.data.store.ListCache
import com.chefski.flank.graph
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Notifies before favourite teams' matches.
 *
 * What is scheduled is brought in line whenever upcoming matches load, favourites or the
 * settings change, and a few times a day in the background.
 */
class MatchReminders(private val context: Context, private val graph: AppGraph) {
    private val alarms = requireNotNull(context.getSystemService<AlarmManager>())
    /** Alarms can't be listed, so what is scheduled is kept here. Not part of the backup. */
    private val pending = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private var upcoming: List<MatchReminderCandidate>? = null

    /** Follows favourites and settings for as long as the app runs. */
    fun start() {
        // Some alarms go without a word: all of them when the app is force-stopped, the exact ones
        // when that permission is taken away.
        graph.scope.launch { reschedule() }
        combine(graph.preferences.remindersEnabled, graph.preferences.reminderLeadTime, graph.favorites.state) { _, _, _ -> }
            .drop(1)
            .onEach { reconcile() }
            .launchIn(graph.scope)
    }

    val canNotify: Boolean get() = NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Whether reminders come on the minute. Otherwise the system may hold them back a while. */
    val isExact: Boolean get() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    /** Plans from a fresh list of upcoming matches. */
    fun update(matches: List<V3Match>) {
        upcoming = matches.map(::MatchReminderCandidate)
        graph.scope.launch { reconcile() }
    }

    /** Brings what is scheduled in line with the settings, favourites and upcoming matches. */
    suspend fun reconcile() = lock.withLock {
        val scheduled = load()
        val isEnabled = graph.preferences.remindersEnabled.value
        keepUpToDate(isEnabled)
        if (!isEnabled) {
            scheduled.forEach(::cancel)
            save(emptyList())
            return@withLock
        }
        val now = Instant.now()
        val favorites = graph.favorites.state.value.teams
        if (upcoming == null && favorites.isNotEmpty()) fetchUpcoming()
        val candidates = upcoming ?: graph.cache.load<List<V3Match>>(ListCache.matchesKey(V3MatchQuery.Upcoming.rawValue))
            ?.map(::MatchReminderCandidate)
        // Those that have fired by now.
        val waiting = scheduled.filter { it.fireDate > now }
        if (candidates == null) {
            val dropped = MatchReminderPlanner.unfollowed(waiting, favorites)
            dropped.forEach(::cancel)
            save(waiting - dropped.toSet())
            return@withLock
        }
        val desired = MatchReminderPlanner.plan(candidates, favorites, graph.preferences.reminderLeadTime.value, now)
        val changes = MatchReminderPlanner.changes(waiting, desired)
        changes.cancelled.forEach(::cancel)
        changes.added.forEach(::schedule)
        save(desired)
    }

    /**
     * Sets every alarm again. They are gone after a restart and an update of the app.
     *
     * On a phone set up from a backup the background job is missing too, as only the settings
     * come along.
     */
    suspend fun reschedule() = withContext(Dispatchers.Default) {
        lock.withLock {
            load().filter { it.fireDate > Instant.now() }.forEach(::schedule)
            if (graph.preferences.remindersEnabled.value) keepUpToDate(true)
        }
    }

    /** Whether [reminder] is still asked for, when its alarm comes later than it was set for. */
    fun isWanted(reminder: MatchReminder): Boolean = graph.preferences.remindersEnabled.value &&
        MatchReminderPlanner.unfollowed(listOf(reminder), graph.favorites.state.value.teams).isEmpty()

    /** Fetches the upcoming matches again, then plans from them. */
    suspend fun refresh() {
        fetchUpcoming()
        reconcile()
    }

    private suspend fun fetchUpcoming() {
        val answer = try {
            graph.api.fetchMatchList(V3MatchQuery.Upcoming)
        } catch (_: VlrApiException) {
            return
        }
        graph.cache.save(answer.value, ListCache.matchesKey(V3MatchQuery.Upcoming.rawValue), answer.isStale)
        upcoming = answer.value.map(::MatchReminderCandidate)
    }

    private fun keepUpToDate(isEnabled: Boolean) {
        val work = WorkManager.getInstance(context)
        if (!isEnabled) {
            work.cancelUniqueWork(UpcomingWorker.NAME)
            return
        }
        work.enqueueUniquePeriodicWork(
            UpcomingWorker.NAME, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<UpcomingWorker>(4, TimeUnit.HOURS)
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .build(),
        )
    }

    private fun schedule(reminder: MatchReminder) {
        val at = reminder.fireDate.toEpochMilli()
        val intent = intent(reminder, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        if (isExact) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }
    }

    private fun cancel(reminder: MatchReminder) {
        intent(reminder, PendingIntent.FLAG_NO_CREATE)?.let(alarms::cancel)
    }

    private fun intent(reminder: MatchReminder, flag: Int): PendingIntent? = PendingIntent.getBroadcast(
        context,
        reminder.matchId,
        Intent(context, ReminderReceiver::class.java)
            .setAction(reminder.identifier)
            .putExtra(ReminderReceiver.REMINDER, FlankJson.encodeToString(reminder)),
        flag or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun load(): List<MatchReminder> = pending.getString(KEY, null)
        ?.let { runCatching { FlankJson.decodeFromString<List<MatchReminder>>(it) }.getOrNull() }.orEmpty()

    private fun save(reminders: List<MatchReminder>) = pending.edit { putString(KEY, FlankJson.encodeToString(reminders)) }

    private companion object {
        const val KEY = "scheduled"
    }
}

/** Shows a reminder when its time has come. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminder = intent.getStringExtra(REMINDER)
            ?.let { runCatching { FlankJson.decodeFromString<MatchReminder>(it) }.getOrNull() } ?: return
        if (!context.graph.reminders.isWanted(reminder)) return
        // The system can hold an alarm back. One about a match that is well under way says
        // nothing any more.
        val late = Duration.between(reminder.fireDate, Instant.now())
        if (late > Duration.ofHours(1)) return
        val notification = NotificationCompat.Builder(context, Channels.reminders(context))
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.brand))
            .setContentTitle(reminder.title(late))
            .setContentText(reminder.body)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openMatch(context, reminder.matchId))
            .setAutoCancel(true)
            // Nobody needs it once the match has been on for a while.
            .setTimeoutAfter(Duration.ofMinutes(150).toMillis())
            .build()
        val manager = NotificationManagerCompat.from(context)
        if (manager.areNotificationsEnabled()) {
            @Suppress("MissingPermission")
            manager.notify(reminder.identifier, 0, notification)
        }
    }

    companion object {
        const val REMINDER = "reminder"
    }
}

/** Sets the alarms again after what clears them. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in Actions) return
        val result = goAsync()
        val graph = context.graph
        graph.scope.launch {
            try {
                graph.reminders.reschedule()
            } finally {
                result.finish()
            }
        }
    }

    private companion object {
        val Actions = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )
    }
}

/** Looks for new matches of favourite teams while the app isn't open. */
class UpcomingWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        applicationContext.graph.reminders.refresh()
        return Result.success()
    }

    companion object {
        const val NAME = "upcoming-matches"
    }
}

internal fun openMatch(context: Context, matchId: Int): PendingIntent = PendingIntent.getActivity(
    context,
    matchId,
    Intent(Intent.ACTION_VIEW, "flank://match/$matchId".toUri(), context, MainActivity::class.java),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)
