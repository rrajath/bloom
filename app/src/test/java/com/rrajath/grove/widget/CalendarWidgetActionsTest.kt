package com.rrajath.grove.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.util.Log
import androidx.glance.GlanceId
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

/**
 * Task 2.2: the calendar widget's actions write its Glance state and drive the
 * snap-back jobs, checked with WorkManager's test driver.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CalendarWidgetActionsTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val zone = ZoneId.of("America/Los_Angeles")
    private val today = LocalDate.of(2026, 12, 8)
    private val appWidgetId = 42
    private lateinit var glanceId: GlanceId
    private val workManager get() = WorkManager.getInstance(context)
    private val driver get() = WorkManagerTestInitHelper.getTestDriver(context)!!

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setMinimumLoggingLevel(Log.DEBUG).setExecutor(SynchronousExecutor()).build(),
        )
        setClock("09:00")
        // A placed widget whose provider is no calendar receiver: the actions' redraw
        // finds no calendar widget to draw, so only state and jobs are exercised.
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(
            appWidgetId,
            AppWidgetProviderInfo().apply { provider = ComponentName(context.packageName, "test.NotACalendarReceiver") },
        )
        glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
    }

    @After
    fun tearDown() {
        CalendarWidgetStore.clock = CalendarWidgetStore.systemClock
    }

    private fun now(time: String, day: LocalDate = today) = ZonedDateTime.of(day, LocalTime.parse(time), zone)

    private fun setClock(time: String, day: LocalDate = today) {
        CalendarWidgetStore.clock = Clock.fixed(now(time, day).toInstant(), zone)
    }

    private fun page(layout: CalendarWidgetLayout, delta: Int) = runBlocking {
        CalendarPageAction().onAction(
            context,
            glanceId,
            actionParametersOf(CalendarWidgetParams.LAYOUT to layout.storageKey, CalendarWidgetParams.DELTA to delta),
        )
    }

    private fun stored() = runBlocking { CalendarWidgetStore.read(context, glanceId) }

    private fun snapBackWork(): List<WorkInfo> =
        workManager.getWorkInfosForUniqueWork(CalendarWidgetSnapBack.workName(appWidgetId)).get()

    private fun pendingSnapBack(): WorkInfo = snapBackWork().single { !it.state.isFinished }

    /** Null once WorkManager pruned the job (REPLACE deletes the job it cancels). */
    private fun stateOf(id: UUID): WorkInfo.State? = workManager.getWorkInfoById(id).get()?.state

    /**
     * Meets [id]'s delay and waits until it has finished: a CoroutineWorker runs
     * doWork on its own dispatcher, so the driver call returns before it ends.
     */
    private fun runJob(id: UUID) = runBlocking {
        driver.setInitialDelayMet(id)
        withTimeout(10_000) { workManager.getWorkInfoByIdFlow(id).first { it?.state?.isFinished == true } }
    }

    @Test
    fun aPageTapStoresTheNextPageAndEnqueuesTheSnapBack() {
        page(CalendarWidgetLayout.MONTH_GRID, +1)

        assertEquals(
            StoredCalendarWidgetState(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 1), now("09:00").toInstant().toEpochMilli()),
            stored(),
        )
        val work = pendingSnapBack()
        assertEquals(WorkInfo.State.ENQUEUED, work.state)
        assertEquals(CalendarWidgetState.SNAP_BACK.toMillis(), work.initialDelayMillis)
    }

    @Test
    fun aSecondTapReplacesTheWaitingJob() {
        page(CalendarWidgetLayout.WEEK_AGENDA, +1)
        val first = pendingSnapBack().id
        setClock("09:04")
        page(CalendarWidgetLayout.WEEK_AGENDA, +1)
        val second = pendingSnapBack().id

        assertNotEquals(first, second)
        assertTrue("first job cancelled or pruned", stateOf(first).let { it == null || it == WorkInfo.State.CANCELLED })
        assertEquals(WorkInfo.State.ENQUEUED, stateOf(second))
        assertEquals(1, snapBackWork().count { !it.state.isFinished })
        // Two weeks on from today's week, stamped at the second tap.
        assertEquals(LocalDate.of(2026, 12, 22), stored().anchor)
        assertEquals(now("09:04").toInstant().toEpochMilli(), stored().touchedAtMillis)
    }

    @Test
    fun runningTheJobClearsTheState() {
        page(CalendarWidgetLayout.TWO_WEEK_GRID, -1)
        val job = pendingSnapBack().id

        runJob(job)

        assertEquals(WorkInfo.State.SUCCEEDED, stateOf(job))
        assertEquals(StoredCalendarWidgetState(), stored())
    }

    @Test
    fun aJobForARemovedWidgetSucceeds() {
        val removedId = 99 // never bound, as after the user removed the widget
        CalendarWidgetSnapBack.schedule(context, removedId)
        val job = workManager.getWorkInfosForUniqueWork(CalendarWidgetSnapBack.workName(removedId)).get().single().id

        runJob(job)

        assertEquals(WorkInfo.State.SUCCEEDED, stateOf(job))
    }

    @Test
    fun aDayTapSelectsItAndKeepsThePage() = runBlocking {
        page(CalendarWidgetLayout.MONTH_AGENDA, +1) // January 2027
        CalendarSelectDayAction().onAction(
            context,
            glanceId,
            actionParametersOf(
                CalendarWidgetParams.LAYOUT to CalendarWidgetLayout.MONTH_AGENDA.storageKey,
                CalendarWidgetParams.DATE to "2026-12-28", // a dimmed outside-month day
            ),
        )
        assertEquals(LocalDate.of(2027, 1, 1), stored().anchor)
        assertEquals(LocalDate.of(2026, 12, 28), stored().selected)
        assertEquals(WorkInfo.State.ENQUEUED, pendingSnapBack().state)
    }

    @Test
    fun aTapOnAStaleWidgetPagesFromToday() {
        page(CalendarWidgetLayout.MONTH_GRID, +1) // January at 09:00
        setClock("09:10") // past the snap-back, but the job hasn't run
        page(CalendarWidgetLayout.MONTH_GRID, +1)
        assertEquals(LocalDate.of(2027, 1, 1), stored().anchor)
    }

    @Test
    fun todayClearsTheStateAndCancelsTheWait() = runBlocking {
        page(CalendarWidgetLayout.WEEK_AGENDA, +1)
        val job = pendingSnapBack().id

        CalendarTodayAction().onAction(context, glanceId, actionParametersOf())

        assertEquals(StoredCalendarWidgetState(), stored())
        assertEquals(WorkInfo.State.CANCELLED, stateOf(job))
    }

    @Test
    fun midnightJobIsKeptAcrossDrawsAndQueuesTheNextOneWhenItRuns() {
        CalendarWidgetSnapBack.scheduleMidnight(context, now("23:58"))
        val first = workManager.getWorkInfosForUniqueWork(CalendarWidgetSnapBack.MIDNIGHT_WORK).get().single()
        assertEquals(2 * 60_000L, first.initialDelayMillis)

        CalendarWidgetSnapBack.scheduleMidnight(context, now("23:59")) // another draw
        assertEquals(first.id, workManager.getWorkInfosForUniqueWork(CalendarWidgetSnapBack.MIDNIGHT_WORK).get().single().id)

        setClock("00:00:01", today.plusDays(1))
        runJob(first.id)

        assertEquals(WorkInfo.State.SUCCEEDED, stateOf(first.id))
        val next = workManager.getWorkInfosForUniqueWork(CalendarWidgetSnapBack.MIDNIGHT_WORK).get().single { !it.state.isFinished }
        assertNotEquals(first.id, next.id)
        assertEquals(CalendarWidgetState.untilNextMidnight(now("00:00:01", today.plusDays(1))).toMillis(), next.initialDelayMillis)
    }
}
