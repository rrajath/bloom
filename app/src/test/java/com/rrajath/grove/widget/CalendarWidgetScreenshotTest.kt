package com.rrajath.grove.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.LocalTime

/**
 * Plates for the four calendar widgets (mockup `internal/calendar-view/widgets.html`)
 * at their default sizes on the mockup's sample vault, today Nov 29, 2026, in Bloom
 * Light and Dark: the header with Today hidden (on today's range) and shown (paged
 * away, or another day selected), the pill grids, the dot grid and week strip with
 * a selected day other than today, and busy and empty day lists.
 *
 * Record goldens:  `./gradlew :app:recordRoborazziDebug`
 * Verify goldens:  `./gradlew :app:verifyRoborazziDebug`
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "xhdpi")
class CalendarWidgetScreenshotTest(private val variant: Variant) {

    enum class Variant(val suffix: String, val dark: Boolean) {
        BLOOM_LIGHT("bloom_light", false),
        BLOOM_DARK("bloom_dark", true),
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = Variant.entries.map { arrayOf(it) }
    }

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val appWidgetId = 41
    private lateinit var glanceId: GlanceId

    @Before
    fun setUp() {
        // Every draw queues the midnight redraw.
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        CalendarWidgetStore.clock = CalendarWidgetFixtures.clockAt()
        CalendarWidgetFixtures.use24HourClock(context)
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(
            appWidgetId,
            AppWidgetProviderInfo().apply { provider = ComponentName(context.packageName, "test.NotACalendarReceiver") },
        )
        glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
        runBlocking { updateAppWidgetState(context, glanceId) { it.clear() } }
    }

    @After
    fun tearDown() {
        CalendarWidgetStore.clock = java.time.Clock.systemDefaultZone()
    }

    /** Stores a page as if the user had paged or picked a day a minute ago. */
    private fun storePage(anchor: LocalDate, selected: LocalDate) = runBlocking {
        val touched = ZonedDateTime.of(CalendarWidgetFixtures.TODAY, LocalTime.of(8, 59), CalendarWidgetFixtures.ZONE)
        updateAppWidgetState(context, glanceId) {
            CalendarWidgetKeys.write(it, StoredCalendarWidgetState(anchor, selected, touched.toInstant().toEpochMilli()))
        }
    }

    private fun capture(layout: CalendarWidgetLayout, name: String, rtl: Boolean = false) {
        val view = CalendarWidgetFixtures.render(context, glanceId, layout, CalendarWidgetFixtures.source(dark = variant.dark), rtl = rtl)
        val outDir = System.getProperty("roborazzi.output.dir") ?: "src/test/snapshots/images"
        // Applied RemoteViews have no Activity, so the plate is the view drawn into a bitmap.
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        bitmap.captureRoboImage(filePath = "$outDir/calendar_widget_${name}_${variant.suffix}.png")
    }

    @Test
    fun monthGrid() = capture(CalendarWidgetLayout.MONTH_GRID, "month_grid")

    /** Paged to January: the header shows Today. */
    @Test
    fun monthGridPaged() {
        storePage(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 1))
        capture(CalendarWidgetLayout.MONTH_GRID, "month_grid_paged")
    }

    @Test
    fun twoWeekGrid() = capture(CalendarWidgetLayout.TWO_WEEK_GRID, "two_week_grid")

    /** Dec 3 (busy) selected: outlined cell, Today shown, a long list. */
    @Test
    fun monthAgendaSelectedBusyDay() {
        storePage(CalendarWidgetFixtures.TODAY, LocalDate.of(2026, 12, 3))
        capture(CalendarWidgetLayout.MONTH_AGENDA, "month_agenda_busy")
    }

    /** Today selected: the list header reads "… · Today". */
    @Test
    fun monthAgendaToday() = capture(CalendarWidgetLayout.MONTH_AGENDA, "month_agenda")

    @Test
    fun monthAgendaEmptyDay() {
        storePage(CalendarWidgetFixtures.TODAY, LocalDate.of(2026, 12, 13))
        capture(CalendarWidgetLayout.MONTH_AGENDA, "month_agenda_empty")
    }

    @Test
    fun weekAgendaSelectedBusyDay() {
        storePage(CalendarWidgetFixtures.TODAY, LocalDate.of(2026, 12, 3))
        capture(CalendarWidgetLayout.WEEK_AGENDA, "week_agenda_busy")
    }

    /** Arabic: mirrored arrows and day order, Saturday's column on the left. */
    @Test
    @Config(qualifiers = "+ar")
    fun monthGridArabicRtl() = capture(CalendarWidgetLayout.MONTH_GRID, "month_grid_rtl_ar", rtl = true)

    /** Arabic, Dec 3 selected: the strip runs right to left, list rows lead from the right. */
    @Test
    @Config(qualifiers = "+ar")
    fun weekAgendaArabicRtl() {
        storePage(CalendarWidgetFixtures.TODAY, LocalDate.of(2026, 12, 3))
        capture(CalendarWidgetLayout.WEEK_AGENDA, "week_agenda_rtl_ar", rtl = true)
    }

    /** Arabic, Dec 3 selected: the month runs right to left, accent dates and the selected fill mirror with it. */
    @Test
    @Config(qualifiers = "+ar")
    fun monthAgendaArabicRtl() {
        storePage(CalendarWidgetFixtures.TODAY, LocalDate.of(2026, 12, 3))
        capture(CalendarWidgetLayout.MONTH_AGENDA, "month_agenda_rtl_ar", rtl = true)
    }

    /** Next week, with Dec 6 (nothing planned) selected. */
    @Test
    fun weekAgendaEmptyDay() {
        storePage(LocalDate.of(2026, 12, 6), LocalDate.of(2026, 12, 6))
        capture(CalendarWidgetLayout.WEEK_AGENDA, "week_agenda_empty")
    }
}
