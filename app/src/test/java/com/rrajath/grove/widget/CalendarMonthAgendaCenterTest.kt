package com.rrajath.grove.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.view.View
import android.widget.TextView
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.widget.CalendarWidgetFixtures.allViews
import com.rrajath.grove.widget.CalendarWidgetFixtures.clickableDescribed
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Month and day agenda dates sit in the middle of their cell, not at its top
 * (widget-view-budget, "Centered date in Month and day agenda cells"): the space
 * above the date's text line equals the space below it, for an unselected day,
 * the selected day and today.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "xhdpi")
class CalendarMonthAgendaCenterTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val density get() = context.resources.displayMetrics.density
    private lateinit var glanceId: GlanceId

    @Before
    fun setUp() {
        CalendarWidgetStore.clock = CalendarWidgetFixtures.clockAt()
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(
            7,
            AppWidgetProviderInfo().apply { provider = ComponentName(context.packageName, "test.NotACalendarReceiver") },
        )
        glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(7)
        runBlocking { updateAppWidgetState(context, glanceId) { it.clear() } }
    }

    @After
    fun tearDown() {
        CalendarWidgetStore.clock = java.time.Clock.systemDefaultZone()
    }

    private fun select(day: LocalDate) = runBlocking {
        updateAppWidgetState(context, glanceId) {
            CalendarWidgetKeys.write(it, StoredCalendarWidgetState(selected = day, touchedAtMillis = CalendarWidgetStore.clock.millis()))
        }
    }

    /** This view's top (px) inside [ancestor], summed up the parent chain: the host isn't in a window. */
    private fun View.topIn(ancestor: View): Int {
        var y = 0
        var v: View = this
        while (v !== ancestor) { y += v.top; v = v.parent as View }
        return y
    }

    /**
     * Space (dp) above and below [date]'s text line inside the cell TalkBack announces
     * as [description], or above and below today's accent circle when [circle].
     */
    private fun gaps(description: String, date: String, circle: Boolean): Pair<Float, Float> {
        val root = CalendarWidgetFixtures.render(context, glanceId, CalendarWidgetLayout.MONTH_AGENDA, CalendarWidgetFixtures.source())
        val cell = root.clickableDescribed(description)
        val text = cell.allViews().filterIsInstance<TextView>().single { it.text.toString() == date }
        val layout = text.layout
        // The circle is the date Text's own sized background (19dp); its line can be taller than that.
        val lineTop = text.topIn(cell) + if (circle) 0 else text.totalPaddingTop + layout.getLineTop(0)
        val lineBottom = if (circle) text.topIn(cell) + text.height else text.topIn(cell) + text.totalPaddingTop + layout.getLineBottom(0)
        val above = (lineTop - cell.paddingTop) / density
        val below = (cell.height - cell.paddingBottom - lineBottom) / density
        return above to below
    }

    private fun assertCentered(description: String, date: String, circle: Boolean = false) {
        val (above, below) = gaps(description, date, circle)
        assertEquals("\"$description\": ${above}dp above the date, ${below}dp below", above, below, 1f)
    }

    @Test
    fun `an unselected day's date is centered in its cell`() = assertCentered("Wednesday, November 18, 2026", "18")

    @Test
    fun `the selected day's date is centered in its fill`() {
        select(LocalDate.of(2026, 11, 18))
        assertCentered("Wednesday, November 18, 2026", "18")
    }

    @Test
    fun `today's circle is centered in its cell when another day is selected`() {
        select(LocalDate.of(2026, 11, 18))
        assertCentered("Sunday, November 29, 2026", "29", circle = true)
    }

    @Test
    fun `today's circle is centered in its cell when selected`() = assertCentered("Sunday, November 29, 2026", "29", circle = true)
}
