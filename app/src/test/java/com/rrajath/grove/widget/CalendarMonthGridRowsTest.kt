package com.rrajath.grove.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.widget.AbsListView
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
import com.rrajath.grove.widget.CalendarWidgetFixtures.allViews
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Month grid draws its week rows as list items with computed heights (each item
 * gets its own Glance view budget). List items can't weight-fill the list, so the
 * rows must fill it without ever making it scroll.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "xhdpi")
class CalendarMonthGridRowsTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var glanceId: GlanceId

    /** The provider's minimum size (`calendar_month_widget_info.xml`). */
    private val minSize = DpSize(250.dp, 320.dp)
    private val defaultSize = CalendarWidgetFixtures.defaultSize(CalendarWidgetLayout.MONTH_GRID)

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(
            11,
            AppWidgetProviderInfo().apply { provider = ComponentName(context.packageName, "test.NotACalendarReceiver") },
        )
        glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(11)
        runBlocking { updateAppWidgetState(context, glanceId) { it.clear() } }
    }

    @After
    fun tearDown() {
        CalendarWidgetStore.clock = java.time.Clock.systemDefaultZone()
    }

    private fun assertRowsFill(today: LocalDate, weeks: Int, size: DpSize, rows: List<PlannedNoteRow>) {
        CalendarWidgetStore.clock = CalendarWidgetFixtures.clockAt(day = today)
        val root = CalendarWidgetFixtures.render(context, glanceId, CalendarWidgetLayout.MONTH_GRID, CalendarWidgetFixtures.source(rows = rows), size)
        val list = root.allViews().filterIsInstance<AbsListView>().single()
        val label = "$today at $size"
        assertEquals("$label: one list item per week row", weeks, list.childCount)
        val bottom = list.getChildAt(list.childCount - 1).bottom
        assertTrue("$label: rows end at $bottom px, past the list's ${list.height - list.paddingBottom} px", bottom <= list.height - list.paddingBottom)
        assertFalse("$label: the list scrolls", list.canScrollVertically(1) || list.canScrollVertically(-1))
        // Rounded down to whole pixels per row: what's left under the last row is under a pixel a row.
        assertTrue("$label: ${list.height - list.paddingBottom - bottom} px left under the rows", list.height - list.paddingBottom - bottom < weeks + 4)
    }

    @Test
    fun `a five-week month fills the list without scrolling at the default and minimum sizes`() {
        assertRowsFill(CalendarWidgetFixtures.TODAY, 5, defaultSize, CalendarWidgetFixtures.rows)
        assertRowsFill(CalendarWidgetFixtures.TODAY, 5, minSize, CalendarWidgetFixtures.rows)
    }

    @Test
    fun `the busiest six-week month fills the list without scrolling at the default and minimum sizes`() {
        assertRowsFill(CalendarWidgetFixtures.WORST_TODAY, 6, defaultSize, CalendarWidgetFixtures.worstCaseRows)
        assertRowsFill(CalendarWidgetFixtures.WORST_TODAY, 6, minSize, CalendarWidgetFixtures.worstCaseRows)
    }
}
