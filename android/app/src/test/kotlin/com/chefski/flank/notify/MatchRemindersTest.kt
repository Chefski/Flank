package com.chefski.flank.notify

import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.chefski.flank.AppGraph
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MatchRemindersTest {
    private val app = RuntimeEnvironment.getApplication()

    @Before fun startWork() = WorkManagerTestInitHelper.initializeTestWorkManager(app)

    private fun jobs() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(UpcomingWorker.NAME).get().map { it.state }

    /** A backup brings the setting to a new phone, but neither the alarms nor the job. */
    @Test
    fun `the background job is back after a restore, without having to load any matches`() = runBlocking {
        val graph = AppGraph(app)
        graph.reminders.reschedule()
        assertEquals("Not while reminders are off", emptyList<WorkInfo.State>(), jobs())

        graph.preferences.setRemindersEnabled(true)
        graph.reminders.reschedule()
        graph.reminders.reschedule()
        assertEquals(listOf(WorkInfo.State.ENQUEUED), jobs())
    }
}
