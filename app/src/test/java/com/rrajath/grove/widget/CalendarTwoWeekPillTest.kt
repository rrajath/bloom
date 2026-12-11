package com.rrajath.grove.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.provider.Settings
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.rrajath.grove.data.PlannedNoteRow
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import com.rrajath.grove.widget.CalendarWidgetFixtures.row
import com.rrajath.grove.widget.CalendarWidgetFixtures.texts
import com.rrajath.grove.widget.CalendarWidgetFixtures.ts
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalTime

/** 2-week grid pills are one text each, time first, at most four a cell (spec: 2-week grid layout, Widget cell overflow). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "xhdpi")
class CalendarTwoWeekPillTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var glanceId: GlanceId

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        CalendarWidgetStore.clock = CalendarWidgetFixtures.clockAt()
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(
            9,
            AppWidgetProviderInfo().apply { provider = ComponentName(context.packageName, "test.NotACalendarReceiver") },
        )
        glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(9)
        runBlocking { updateAppWidgetState(context, glanceId) { it.clear() } }
    }

    @After
    fun tearDown() {
        CalendarWidgetStore.clock = java.time.Clock.systemDefaultZone()
    }

    private fun texts(rows: List<PlannedNoteRow>, size: DpSize = CalendarWidgetFixtures.defaultSize(CalendarWidgetLayout.TWO_WEEK_GRID)) =
        CalendarWidgetFixtures.render(context, glanceId, CalendarWidgetLayout.TWO_WEEK_GRID, CalendarWidgetFixtures.source(rows = rows), size).texts()

    private val standup = listOf(row("Standup", "work.org", "TODO", scheduled = ts("2026-12-08", "10:00")))

    @Test
    fun `a timed pill reads the start time then the title, in 24-hour format`() {
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "24")
        assertTrue(texts(standup).toString(), "⁨10:00⁩ Standup" in texts(standup))
    }

    @Test
    fun `a pill for a time range reads only its start time`() {
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "24")
        val texts = texts(listOf(row("Team sync", "work.org", active = ts("2026-12-08", "10:00", "10:45"))))
        assertTrue(texts.toString(), "\u206810:00\u2069 Team sync" in texts)
    }

    @Test
    fun `a timed pill reads the start time then the title, in 12-hour format`() {
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "12")
        val pill = Regex("⁨10:00[\\s ]AM⁩ Standup")
        val texts = texts(standup)
        assertTrue(texts.toString(), texts.any { pill.matches(it) })
    }

    @Test
    fun `an untimed pill shows only its title`() {
        val texts = texts(listOf(row("Renew passport", "travel.org", "TODO", deadline = ts("2026-12-08"))))
        assertTrue(texts.toString(), "Renew passport" in texts)
    }

    @Test
    fun `seven entries in a cell tall enough for six show four pills and +3 more`() {
        val rows = (1..7).map { row("Busy $it", "work.org", "TODO", scheduled = ts("2026-12-09")) }
        // 900dp tall: each of the two rows has room for far more than six one-line pills.
        val texts = texts(rows, DpSize(360.dp, 900.dp))
        assertEquals(texts.toString(), listOf("Busy 1", "Busy 2", "Busy 3", "Busy 4"), texts.filter { it.startsWith("Busy") })
        assertTrue(texts.toString(), bidiIsolate("+3 more") in texts)
    }

    @Test
    fun `a right-to-left title keeps its time whole as an isolate before it`() {
        val entry = CalendarEntry(
            "work.org", 0, "פגישה", CalendarKind.SCHEDULED,
            isDone = false, isRepeat = false, start = LocalTime.of(10, 0), end = null,
        )
        // FSI/PDI: the first strong character (the Hebrew title) sets the paragraph direction, the time stays "10:00".
        assertEquals("⁨10:00⁩ פגישה", twoWeekPillText(entry, is24Hour = true))
    }
}
