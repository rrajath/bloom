package com.rrajath.grove.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.os.Bundle
import android.os.Parcel
import android.util.SizeF
import android.widget.RemoteViews
import androidx.compose.ui.unit.DpSize
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.data.PlannedNoteRow
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.support.appModuleDir
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.ceil

/**
 * The byte budget: how large each home-screen widget's [RemoteViews] parcel is, as
 * sent to the launcher in one binder call. Past the 1 MB binder limit the update fails
 * with `TransactionTooLargeException` and the widget silently stops changing (perf
 * session A, 2026-12-09). Calendar widgets are composed at the two sizes a phone
 * launcher reports (portrait and landscape), since Glance ships both in one parcel.
 *
 * Two checks: every widget against its checked-in baseline in [budgetFile] (size +
 * 10%, rounded up to a KB), and every calendar widget on the busiest month
 * ([CalendarWidgetFixtures.worstCaseRows]) under [HARD_CAP_BYTES], half the binder
 * limit. A normal run never writes the file. After an intended change:
 *
 * UPDATE_WIDGET_BYTE_BUDGET=1 ./gradlew testDebugUnitTest --tests "*WidgetByteBudgetTest" --rerun
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34], qualifiers = "xhdpi")
class WidgetByteBudgetTest {

    private val app = ApplicationProvider.getApplicationContext<GroveApplication>()
    private val budgetFile = File(appModuleDir, "src/test/resources/widget-byte-budget.txt")

    private enum class Widget(val key: String, val calendar: CalendarWidgetLayout? = null) {
        CAPTURE("capture"),
        AGENDA("agenda"),
        CLOCK("clock"),
        MONTH_GRID("month_grid", CalendarWidgetLayout.MONTH_GRID),
        MONTH_AGENDA("month_agenda", CalendarWidgetLayout.MONTH_AGENDA),
        WEEK_STRIP("week_strip", CalendarWidgetLayout.WEEK_AGENDA),
        TWO_WEEK_GRID("two_week_grid", CalendarWidgetLayout.TWO_WEEK_GRID),
    }

    private val glanceIds = mutableMapOf<Widget, GlanceId>()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        CalendarWidgetStore.clock = CalendarWidgetFixtures.clockAt()
        CalendarWidgetFixtures.use24HourClock(app)
        Widget.entries.forEachIndexed { i, widget ->
            val appWidgetId = 90 + i
            shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(
                appWidgetId,
                AppWidgetProviderInfo().apply { provider = ComponentName(app.packageName, "test.NotAReceiver$i") },
            )
            val id = GlanceAppWidgetManager(app).getGlanceIdBy(appWidgetId)
            runBlocking { updateAppWidgetState(app, id) { it.clear() } }
            glanceIds[widget] = id
        }
        HomeWidgetFixtures.seed(app)
    }

    @After
    fun tearDown() {
        CalendarWidgetStore.clock = java.time.Clock.systemDefaultZone()
        app.database.close()
    }

    /** A phone launcher's landscape cell for the same widget: wider and shorter. */
    private fun landscape(portrait: DpSize) = DpSize(portrait.width * 1.8f, portrait.height * 0.55f)

    private fun bytes(views: RemoteViews): Int {
        val parcel = Parcel.obtain()
        return try {
            views.writeToParcel(parcel, 0)
            parcel.dataSize()
        } finally {
            parcel.recycle()
        }
    }

    private fun compose(widget: GlanceAppWidget, id: GlanceId, size: DpSize? = null, options: Bundle? = null): RemoteViews =
        runBlocking {
            val state = getAppWidgetState(app, PreferencesGlanceStateDefinition, id)
            widget.compose(app, id, options = options, size = size, state = state)
        }

    private fun calendarBytes(widget: Widget, rows: List<PlannedNoteRow>): Int {
        val layout = widget.calendar!!
        val portrait = CalendarWidgetFixtures.defaultSize(layout)
        val sizes = arrayListOf(portrait, landscape(portrait)).map { SizeF(it.width.value, it.height.value) }
        val options = Bundle().apply { putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, ArrayList(sizes)) }
        val source = CalendarWidgetFixtures.source(rows = rows)
        return bytes(compose(CalendarWidget(layout) { source }, glanceIds.getValue(widget), options = options))
    }

    private fun size(widget: Widget): Int = when (widget) {
        Widget.CAPTURE -> bytes(compose(CaptureWidget(), glanceIds.getValue(widget), HomeWidgetFixtures.CAPTURE_SIZE))
        Widget.AGENDA -> bytes(compose(LedgerWidget(), glanceIds.getValue(widget), HomeWidgetFixtures.AGENDA_SIZE))
        Widget.CLOCK -> bytes(compose(ClockWidget(), glanceIds.getValue(widget), HomeWidgetFixtures.CLOCK_SIZE))
        else -> calendarBytes(widget, CalendarWidgetFixtures.budgetRows)
    }

    private fun budgetFor(bytes: Int): Int = (ceil(bytes * 1.10 / 1024) * 1024).toInt()

    @Test
    fun `every widget's update parcel stays within its byte budget`() {
        val sizes = Widget.entries.associateWith { size(it) }
        if (System.getenv(UPDATE_ENV) == "1") {
            budgetFile.parentFile!!.mkdirs()
            budgetFile.writeText(
                "# Byte budget per home-screen widget update parcel: bytes + 10%, rounded up to a KB. See WidgetByteBudgetTest.\n" +
                    Widget.entries.joinToString("") { "${it.key}=${budgetFor(sizes.getValue(it))}\n" },
            )
            println("Wrote ${budgetFile.relativeTo(appModuleDir)}: " + sizes.entries.joinToString { "${it.key.key}=${it.value}" })
            return
        }
        assertTrue("missing ${budgetFile.relativeTo(appModuleDir)}; run $REGENERATE", budgetFile.isFile)
        val budgets = budgetFile.readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line -> line.substringBefore('=').trim() to line.substringAfter('=').trim().toInt() }
        val over = Widget.entries.mapNotNull { widget ->
            val size = sizes.getValue(widget)
            val budget = budgets[widget.key] ?: return@mapNotNull "${widget.key}: $size bytes, no budget recorded"
            if (size > budget) "${widget.key}: $size bytes, budget $budget" else null
        }
        if (over.isNotEmpty()) {
            fail(
                "Widget update parcels grew past their budget:\n" + over.joinToString("\n") { "  $it" } +
                    "\nShrink the view tree, or if the growth is intended, regenerate the budgets:\n  $REGENERATE",
            )
        }
    }

    @Test
    fun `calendar widgets on the busiest month stay under half the binder limit`() {
        CalendarWidgetStore.clock = CalendarWidgetFixtures.clockAt(day = CalendarWidgetFixtures.WORST_TODAY)
        val sizes = Widget.entries.filter { it.calendar != null }
            .associate { it.key to calendarBytes(it, CalendarWidgetFixtures.worstCaseRows) }
        println("Busiest-month parcels: $sizes")
        val over = sizes.filterValues { it > HARD_CAP_BYTES }
        assertTrue("Over $HARD_CAP_BYTES bytes (binder limit 1 MB): $over", over.isEmpty())
    }

    private companion object {
        const val UPDATE_ENV = "UPDATE_WIDGET_BYTE_BUDGET"
        const val REGENERATE = "UPDATE_WIDGET_BYTE_BUDGET=1 ./gradlew testDebugUnitTest --tests \"*WidgetByteBudgetTest\" --rerun"
        const val HARD_CAP_BYTES = 512 * 1024
    }
}
