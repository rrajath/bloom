package com.rrajath.grove.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.view.View
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.support.appModuleDir
import com.rrajath.grove.widget.CalendarWidgetFixtures.allViews
import com.rrajath.grove.widget.CalendarWidgetFixtures.texts
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.ceil
import kotlin.math.max

/**
 * The view budget: how many views each of the seven home-screen widgets inflates
 * to on a host, rendered with its standard content (list rows included), against
 * the checked-in [budgetFile]. A widget's tap and redraw cost scales with its view
 * count, and Glance turns many modifiers into extra wrapper views, so a new wrapper
 * around every calendar cell shows up here before it shows up as a slow tap.
 *
 * Budget = count + max(2, 3% of count), rounded up. A normal run never writes the
 * file. After an intended change (or a Glance upgrade that adds or drops wrappers):
 *
 * UPDATE_WIDGET_VIEW_BUDGET=1 ./gradlew testDebugUnitTest --tests "*WidgetViewBudgetTest" --rerun
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34], qualifiers = "xhdpi")
class WidgetViewBudgetTest {

    private val app = ApplicationProvider.getApplicationContext<GroveApplication>()
    private val budgetFile = File(appModuleDir, "src/test/resources/widget-view-budget.txt")

    /** The seven widgets, in the budget file's order, with the key each budget line uses. */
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
        // Every calendar draw queues the midnight redraw.
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        CalendarWidgetStore.clock = CalendarWidgetFixtures.clockAt()
        CalendarWidgetFixtures.use24HourClock(app)
        Widget.entries.forEachIndexed { i, widget ->
            val appWidgetId = 60 + i
            shadowOf(AppWidgetManager.getInstance(app)).putWidgetInfo(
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

    private fun render(widget: Widget): View {
        val id = glanceIds.getValue(widget)
        widget.calendar?.let { layout ->
            return CalendarWidgetFixtures.render(app, id, layout, CalendarWidgetFixtures.source(rows = CalendarWidgetFixtures.budgetRows))
        }
        return when (widget) {
            Widget.CAPTURE -> HomeWidgetFixtures.renderCapture(app, id)
            Widget.AGENDA -> HomeWidgetFixtures.renderAgenda(app, id)
            Widget.CLOCK -> HomeWidgetFixtures.renderClock(app, id)
            else -> error("unreachable: $widget")
        }
    }

    /** Every descendant view of the host, the host's own frame excluded. */
    private fun count(widget: Widget): Int = render(widget).allViews().size - 1

    private fun allowance(count: Int): Int = max(2, ceil(count * 0.03).toInt())

    private fun budgetFor(count: Int): Int = count + allowance(count)

    @Test
    fun `render helpers show each widget's own content`() {
        val capture = render(Widget.CAPTURE).texts()
        assertTrue("capture: $capture", app.getString(R.string.widget_capture_label) in capture)
        val agenda = render(Widget.AGENDA).texts()
        assertTrue("agenda title: $agenda", app.getString(R.string.widget_view_agenda) in agenda)
        assertTrue("agenda list rows: $agenda", "Overdue task 4" in agenda)
        // The default 2x1 tile shows only the running clock's timer, no title.
        val clock = render(Widget.CLOCK).allViews()
        assertTrue("clock: no running timer in ${clock.map { it.javaClass.simpleName }}", clock.any { it is android.widget.Chronometer })
        val monthAgenda = render(Widget.MONTH_AGENDA).texts()
        assertTrue("month agenda day list: $monthAgenda", "Budget item ${CalendarWidgetFixtures.TODAY} #2" in monthAgenda)
    }

    @Test
    fun `every widget draws within its view budget`() {
        val counts = Widget.entries.associateWith { count(it) }
        if (System.getenv(UPDATE_ENV) == "1") {
            budgetFile.parentFile.mkdirs()
            budgetFile.writeText(
                "# View budget per home-screen widget: count + max(2, 3%). See WidgetViewBudgetTest.\n" +
                    Widget.entries.joinToString("") { "${it.key}=${budgetFor(counts.getValue(it))}\n" },
            )
            println("Wrote ${budgetFile.relativeTo(appModuleDir)}: " + counts.entries.joinToString { "${it.key.key}=${it.value}" })
            return
        }
        assertTrue("missing ${budgetFile.relativeTo(appModuleDir)}; run $REGENERATE", budgetFile.isFile)
        val budgets = budgetFile.readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line -> line.substringBefore('=').trim() to line.substringAfter('=').trim().toInt() }

        val over = Widget.entries.mapNotNull { widget ->
            val count = counts.getValue(widget)
            val budget = budgets[widget.key] ?: return@mapNotNull "${widget.key}: $count views, no budget recorded"
            if (count > budget) "${widget.key}: $count views, budget $budget" else null
        }
        Widget.entries.forEach { widget ->
            val count = counts.getValue(widget)
            val budget = budgets[widget.key] ?: return@forEach
            if (budget - count > 2 * allowance(count)) {
                println("View budget for ${widget.key} can be lowered: $count views, budget $budget. Run $REGENERATE")
            }
        }
        if (over.isNotEmpty()) {
            fail(
                "Widgets draw more views than their budget:\n" + over.joinToString("\n") { "  $it" } +
                    "\nFlatten the new wrappers, or if the growth is intended, regenerate the budgets:\n  $REGENERATE",
            )
        }
    }

    /**
     * The widget-view-budget change's targets, against the counts recorded before
     * its flattening. Enabled once the calendar cells are flattened; removed when
     * the change is archived and the budget file is the guard.
     */
    @Ignore("enabled when the calendar cells are flattened (widget-view-budget group 4)")
    @Test
    fun `flattened calendar widgets draw fewer views than before`() {
        // Widget to (before count, highest share of it allowed after flattening).
        val targets = mapOf(
            Widget.MONTH_AGENDA to (BEFORE_MONTH_AGENDA to 0.70),
            Widget.WEEK_STRIP to (BEFORE_WEEK_STRIP to 0.85),
            Widget.MONTH_GRID to (BEFORE_MONTH_GRID to 1.0),
            Widget.TWO_WEEK_GRID to (BEFORE_TWO_WEEK_GRID to 1.0),
        )
        val missed = targets.mapNotNull { (widget, target) ->
            val (before, share) = target
            val count = count(widget)
            if (count > before * share) "${widget.key}: $count views, target at most ${(share * 100).toInt()}% of $before" else null
        }
        assertTrue("Calendar widgets missed their flattening targets:\n  ${missed.joinToString("\n  ")}", missed.isEmpty())
    }

    /**
     * Glance 1.2 gives a widget at most 500 view ids and throws past that, so the
     * launcher shows its error placeholder. Every calendar widget must still draw
     * the busiest month ([CalendarWidgetFixtures.worstCaseRows]).
     */
    @Ignore("enabled when the calendar cells are flattened (widget-view-budget group 4)")
    @Test
    fun `calendar widgets draw the busiest month under Glance's view cap`() {
        val tooMany = Widget.entries.mapNotNull { widget ->
            val layout = widget.calendar ?: return@mapNotNull null
            val source = CalendarWidgetFixtures.source(rows = CalendarWidgetFixtures.worstCaseRows)
            runCatching { CalendarWidgetFixtures.render(app, glanceIds.getValue(widget), layout, source) }
                .exceptionOrNull()?.let { "${widget.key}: $it" }
        }
        assertTrue("Over Glance's view cap with four entries on every day:\n  ${tooMany.joinToString("\n  ")}", tooMany.isEmpty())
    }

    companion object {
        const val UPDATE_ENV = "UPDATE_WIDGET_VIEW_BUDGET"
        const val REGENERATE = "$UPDATE_ENV=1 ./gradlew testDebugUnitTest --tests \"*WidgetViewBudgetTest\" --rerun"

        // View counts before the calendar cells were flattened, with the standard content above.
        const val BEFORE_MONTH_GRID = 335
        const val BEFORE_MONTH_AGENDA = 489
        const val BEFORE_WEEK_STRIP = 264
        const val BEFORE_TWO_WEEK_GRID = 274
    }
}
