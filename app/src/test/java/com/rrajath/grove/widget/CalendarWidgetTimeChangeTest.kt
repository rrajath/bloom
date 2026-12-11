package com.rrajath.grove.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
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
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone

/**
 * A clock or timezone change moves local midnight, which the queued midnight redraw
 * (a fixed delay) can't follow. The manifest receiver replaces it with a redraw now,
 * and the widgets' clock follows the device's zone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CalendarWidgetTimeChangeTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val workManager get() = WorkManager.getInstance(context)
    private val savedZone: TimeZone = TimeZone.getDefault()

    @Before
    fun setUp() {
        // An executor that drops every worker: jobs are queued, never run.
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor { }.build())
    }

    @After
    fun tearDown() {
        // Cancelled while WorkManager's database is open: see WidgetRefreshAfterIndexChangeTest.
        workManager.cancelAllWork().result.get()
        TimeZone.setDefault(savedZone)
    }

    private fun placeCalendarWidget() {
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(
            91,
            AppWidgetProviderInfo().apply { provider = ComponentName(context, CalendarWeekAgendaWidgetReceiver::class.java) },
        )
    }

    private fun midnightJobs(): List<WorkInfo> =
        workManager.getWorkInfosForUniqueWork(CalendarWidgetSnapBack.MIDNIGHT_WORK).get()

    private fun broadcast(action: String) = CalendarWidgetTimeChangeReceiver().onReceive(context, Intent(action))

    @Test
    fun `the receiver is declared for both clock broadcasts`() {
        for (action in listOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)) {
            val receivers = context.packageManager.queryBroadcastReceivers(Intent(action).setPackage(context.packageName), 0)
            assertTrue(action, receivers.any { it.activityInfo.name == CalendarWidgetTimeChangeReceiver::class.java.name })
        }
    }

    @Test
    fun `a timezone change replaces the waiting midnight job with a redraw now`() {
        placeCalendarWidget()
        val zone = ZoneId.of("America/Los_Angeles")
        CalendarWidgetSnapBack.scheduleMidnight(context, ZonedDateTime.of(LocalDate.of(2026, 12, 8), LocalTime.of(9, 0), zone))
        val waiting = midnightJobs().single()
        assertEquals(15 * 3_600_000L, waiting.initialDelayMillis)

        broadcast(Intent.ACTION_TIMEZONE_CHANGED)

        // REPLACE cancels the waiting job and drops it from the unique chain.
        val now = midnightJobs().single()
        assertNotEquals(waiting.id, now.id)
        assertTrue(workManager.getWorkInfoById(waiting.id).get()?.state?.isFinished ?: true)
        assertEquals("the redraw runs at once", 0L, now.initialDelayMillis)
    }

    @Test
    fun `a manual clock change also redraws now`() {
        placeCalendarWidget()

        broadcast(Intent.ACTION_TIME_CHANGED)

        assertEquals(0L, midnightJobs().single().initialDelayMillis)
    }

    @Test
    fun `without a calendar widget nothing is queued`() {
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(
            92,
            AppWidgetProviderInfo().apply { provider = ComponentName(context, LedgerWidgetReceiver::class.java) },
        )

        broadcast(Intent.ACTION_TIMEZONE_CHANGED)

        assertTrue(midnightJobs().isEmpty())
    }

    @Test
    fun `the widgets' clock follows a timezone change in a running process`() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
        val before = ZonedDateTime.now(CalendarWidgetStore.systemClock).zone

        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))

        assertEquals(ZoneId.of("America/Los_Angeles"), before)
        assertEquals(ZoneId.of("Asia/Tokyo"), ZonedDateTime.now(CalendarWidgetStore.systemClock).zone)
    }
}
