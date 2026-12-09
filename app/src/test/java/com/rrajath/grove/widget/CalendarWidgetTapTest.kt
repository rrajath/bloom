package com.rrajath.grove.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.rrajath.grove.R
import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.widget.CalendarWidgetFixtures.clickableDescribed
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Grid cell and header taps open the Calendar tab on the right view and date (task 4.5). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "xhdpi")
class CalendarWidgetTapTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var glanceId: GlanceId

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        CalendarWidgetStore.clock = CalendarWidgetFixtures.clockAt()
        shadowOf(AppWidgetManager.getInstance(context)).putWidgetInfo(
            7,
            AppWidgetProviderInfo().apply { provider = ComponentName(context.packageName, "test.NotACalendarReceiver") },
        )
        glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(7)
        runBlocking { updateAppWidgetState(context, glanceId) { it.clear() } }
        shadowOf(context).clearNextStartedActivities()
    }

    @After
    fun tearDown() {
        CalendarWidgetStore.clock = java.time.Clock.systemDefaultZone()
    }

    private fun tap(layout: CalendarWidgetLayout, description: String): Intent {
        val root = CalendarWidgetFixtures.render(context, glanceId, layout, CalendarWidgetFixtures.source())
        root.clickableDescribed(description).performClick()
        val started: Intent? = shadowOf(context).nextStartedActivity
        assertNotNull("tapping \"$description\" started nothing", started)
        return started!!
    }

    @Test
    fun `a 2-week grid cell opens the Calendar 2-week view on that date with its day sheet`() {
        val day = LocalDate.of(2026, 12, 3)
        val intent = tap(CalendarWidgetLayout.TWO_WEEK_GRID, "Thursday, December 3, 2026")
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(DeepLinks.calendar(AgendaCalendarView.TWO_WEEKS, day, sheet = true), intent.dataString)
    }

    @Test
    fun `two cells fire distinct data URIs, so their pending intents never collapse`() {
        val a = tap(CalendarWidgetLayout.TWO_WEEK_GRID, "Thursday, December 3, 2026").dataString
        val b = tap(CalendarWidgetLayout.TWO_WEEK_GRID, "Friday, December 4, 2026").dataString
        assert(a != b) { "$a == $b" }
    }

    @Test
    fun `the week strip widget's title opens the Calendar week view on its visible range`() {
        val open = context.getString(R.string.calendar_widget_open, context.getString(R.string.app_name))
        val intent = tap(CalendarWidgetLayout.WEEK_AGENDA, open)
        assertEquals(DeepLinks.calendar(AgendaCalendarView.WEEK, CalendarWidgetFixtures.TODAY, sheet = false), intent.dataString)
    }
}
