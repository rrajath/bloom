package com.rrajath.grove.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.testing.TestGroveApplication
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The debounced index-change refresh starts a Glance session (a redraw) only for
 * calendar widgets that don't already have one running: a live session follows
 * [GroveApplication.widgetNotes] and has redrawn itself (PERFORMANCE_AUDIT_2026-12-09 #2).
 * Observed through the session work Glance queues per widget (`appWidget-<id>`);
 * the work never runs here, so nothing else in the session interferes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class WidgetRefreshAfterIndexChangeTest {

    private val app = ApplicationProvider.getApplicationContext<GroveApplication>()
    private val live = 81
    private val idle = 82

    @Before
    fun setUp() {
        // An executor that drops every worker: sessions are queued, never started.
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor { }.build())
        listOf(live, idle).forEach { id ->
            shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(
                id,
                AppWidgetProviderInfo().apply { provider = ComponentName(app, CalendarMonthWidgetReceiver::class.java) },
            )
        }
    }

    /**
     * Cancels the queued sessions while WorkManager's database is still open. A worker
     * left pending is finalized by the GC later, and its future then writes to a closed
     * database, failing whichever test is running at that moment.
     */
    @After
    fun tearDown() {
        WorkManager.getInstance(app).cancelAllWork().result.get()
    }

    private fun sessionQueued(appWidgetId: Int): Boolean =
        WorkManager.getInstance(app).getWorkInfosForUniqueWork("appWidget-$appWidgetId").get().isNotEmpty()

    /** Runs [refresh] while [live]'s session is marked running, as a real session would be. */
    private fun withLiveSession(refresh: suspend () -> Unit) = runBlocking {
        val glanceId = GlanceAppWidgetManager(app).getGlanceIdBy(live)
        val session = launch { WidgetSessions.track(glanceId) { awaitCancellation() } }
        yield()
        assertTrue(WidgetSessions.isLive(glanceId))
        refresh()
        session.cancel()
        session.join()
        assertFalse("a cancelled session is no longer live", WidgetSessions.isLive(glanceId))
    }

    @Test
    fun `an index change redraws only the calendar widgets without a live session`() {
        withLiveSession { Widgets.refreshCalendars(app, skipLive = true) }

        assertFalse("live widget was drawn twice", sessionQueued(live))
        assertTrue("idle widget missed the change", sessionQueued(idle))
    }

    @Test
    fun `other refreshes still redraw live widgets`() {
        // A language or direction change: the live session has no reason to redraw by itself.
        withLiveSession { Widgets.refreshCalendars(app) }

        assertEquals(listOf(true, true), listOf(live, idle).map(::sessionQueued))
    }
}
