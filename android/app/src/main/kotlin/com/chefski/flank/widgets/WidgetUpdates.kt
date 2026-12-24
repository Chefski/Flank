package com.chefski.flank.widgets

import android.content.Context
import android.os.Build
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.chefski.flank.AppGraph
import com.chefski.flank.BuildConfig
import com.chefski.flank.data.widget.MatchWidgetTimeline
import com.chefski.flank.data.widget.WidgetMatchLoader
import com.chefski.flank.data.widget.WidgetStore
import com.chefski.flank.data.model.WidgetMatchList
import com.chefski.flank.graph
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update

/** What the widgets show, and when they are drawn again. */
class WidgetUpdates(private val context: Context, private val graph: AppGraph) {
    val store = WidgetStore(File(context.filesDir, "widgets"))
    private val loader by lazy { WidgetMatchLoader(graph.api, store) }
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Goes up when there is something new to draw. Glance keeps widgets that it has just drawn running. */
    private val _edition = MutableStateFlow(0)
    val edition: StateFlow<Int> = _edition.asStateFlow()

    /** Draws the widgets again when the app learns something they show. */
    @OptIn(FlowPreview::class)
    fun start() {
        merge(changes, graph.favorites.state.drop(1), graph.spoilers.state.drop(1))
            // The Matches tab loads three lists at once.
            .debounce(1_000)
            .onEach { if (hasWidgets()) redraw() }
            .launchIn(graph.scope)
    }

    /** Keeps a list the app has just loaded. */
    fun listSaved(json: String, key: String) {
        if (store.saveList(json, key, Instant.now())) changes.tryEmit(Unit)
    }

    /** Loads new matches and draws them. Returns how long they are good for, or null without widgets. */
    suspend fun refresh(): Duration? {
        if (!hasWidgets()) return null
        val favorites = graph.favorites.state.value.teams
        val showsLive = GlanceAppWidgetManager(context).getGlanceIds(LiveScoresWidget::class.java).isNotEmpty()
        val live = if (showsLive) loader.load(WidgetMatchList.Live) else null
        val upcoming = loader.loadUpcoming(favorites)
        redraw()
        val now = Instant.now()
        val timeline = MatchWidgetTimeline.of(
            showsLive, live?.snapshot, upcoming.snapshot, failed = live?.failed == true || upcoming.failed,
            favorites, liveLimit = 1, now, ZoneId.systemDefault(),
        )
        // Whatever comes first: new data, or a match that starts and makes way for the next one.
        return Duration.between(now, listOfNotNull(timeline.refreshAt, timeline.entries.getOrNull(1)?.date).min())
    }

    private suspend fun redraw() {
        _edition.update { it + 1 }
        NextMatchWidget().updateAll(context)
        LiveScoresWidget().updateAll(context)
    }

    private suspend fun hasWidgets(): Boolean {
        val manager = GlanceAppWidgetManager(context)
        return manager.getGlanceIds(NextMatchWidget::class.java).isNotEmpty() || manager.getGlanceIds(LiveScoresWidget::class.java).isNotEmpty()
    }

    /** Shows real widgets in the picker, on versions that can. Once per version of the app. */
    suspend fun publishPreviews() {
        if (Build.VERSION.SDK_INT < 35 || graph.values.getInt(PREVIEWS) == BuildConfig.VERSION_CODE) return
        val manager = GlanceAppWidgetManager(context)
        // The system takes only a few an hour. If it has had enough, the next start tries again.
        val results = listOf(manager.setWidgetPreviews(NextMatchReceiver::class), manager.setWidgetPreviews(LiveScoresReceiver::class))
        if (results.all { it == GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS }) {
            graph.values.putInt(PREVIEWS, BuildConfig.VERSION_CODE)
        }
    }

    companion object {
        private const val WORK = "widgets"
        private const val PREVIEWS = "widgetPreviews.version"

        /** Refreshes now, in place of what was planned before. */
        fun refreshNow(context: Context) = enqueue(context, Duration.ZERO, ExistingWorkPolicy.REPLACE)

        /** To be called from the worker itself, which taking its place would cancel. */
        internal fun refreshNext(context: Context, delay: Duration) = enqueue(context, delay, ExistingWorkPolicy.APPEND_OR_REPLACE)

        private fun enqueue(context: Context, delay: Duration, policy: ExistingWorkPolicy) {
            val request = OneTimeWorkRequestBuilder<WidgetWorker>()
                .setInitialDelay(delay.toMillis().coerceAtLeast(0), TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request)
        }
    }
}

class WidgetWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        applicationContext.graph.widgets.refresh()?.let { WidgetUpdates.refreshNext(applicationContext, it) }
        return Result.success()
    }
}
