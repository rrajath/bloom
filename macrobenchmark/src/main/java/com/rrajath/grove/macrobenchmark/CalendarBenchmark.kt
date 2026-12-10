package com.rrajath.grove.macrobenchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitNotebooks
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitObject
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitSelector
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The calendar perf gate: open Agenda › Calendar in Month view on a vault of
 * [HEADINGS] dated headings, then page forward six months by swiping.
 * [pageWeekSixWeeks] does the same for six weeks of the Week time grid.
 *
 * Budgets (design D5 / task 9.2): no janky frames while paging (read
 * `frameOverrunMs`, which should stay at or below 0 at P90+), and each Month
 * projection under 16ms (`monthProjectionMaxMs`, from the app's
 * `CalendarProjection:MONTH` trace section, see `AgendaCalendarState.projectionSection`).
 *
 * Run: `./gradlew :macrobenchmark:connectedBenchmarkReleaseAndroidTest
 *   -Pandroid.testInstrumentationRunnerArguments.class=com.rrajath.grove.macrobenchmark.CalendarBenchmark`
 */
@RunWith(AndroidJUnit4::class)
class CalendarBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @OptIn(ExperimentalMetricApi::class)
    @Test
    fun pageMonthSixMonths() = rule.measureRepeated(
        packageName = BenchmarkVault.TARGET_PACKAGE,
        metrics = listOf(
            FrameTimingMetric(),
            TraceSectionMetric(MONTH_SECTION, TraceSectionMetric.Mode.Max, "monthProjectionMax"),
            TraceSectionMetric(MONTH_SECTION, TraceSectionMetric.Mode.Average, "monthProjectionAverage"),
        ),
        compilationMode = CompilationMode.Partial(),
        iterations = ITERATIONS,
        // See ScrollBenchmark: kill in setupBlock rather than StartupMode.COLD.
        setupBlock = {
            killProcess()
            pressHome()
            startActivityAndWait {
                it.putExtra(BenchmarkVault.EXTRA_DIRECT_VAULT, true)
                it.putExtra(BenchmarkVault.EXTRA_CALENDAR_HEADINGS, HEADINGS)
            }
            device.awaitNotebooks()
            openCalendar(BenchmarkVault.CALENDAR_VIEW_MONTH)
        },
    ) {
        val pager = device.findObject(By.res(BenchmarkVault.CALENDAR_PAGER))
        pager.setGestureMargin(device.displayWidth / 5)
        repeat(PAGES) {
            val before = device.findObject(By.res(BenchmarkVault.CALENDAR_TITLE))?.text
            pager.swipe(Direction.LEFT, 0.8f)
            // A swipe settles on the next month once the title moves; wait for it before the next one.
            if (before != null) {
                device.wait(Until.gone(By.res(BenchmarkVault.CALENDAR_TITLE).text(before)), PAGE_SETTLE_MS)
            }
            device.waitForIdle()
        }
    }

    /**
     * Six weeks of the Week time grid, paged with the next-week arrow: a phone
     * shows Week in 5 columns by default, where the pager can't swipe because
     * the day columns scroll sideways. Each tap jumps the pager to a page it
     * composes from scratch, so this measures building a full week of time
     * blocks. Same vault and budgets as [pageMonthSixMonths]; the vault's
     * timed headings give about 30 timed blocks a week.
     */
    @OptIn(ExperimentalMetricApi::class)
    @Test
    fun pageWeekSixWeeks() = rule.measureRepeated(
        packageName = BenchmarkVault.TARGET_PACKAGE,
        metrics = listOf(
            FrameTimingMetric(),
            TraceSectionMetric(WEEK_SECTION, TraceSectionMetric.Mode.Max, "weekProjectionMax"),
            TraceSectionMetric(WEEK_SECTION, TraceSectionMetric.Mode.Average, "weekProjectionAverage"),
        ),
        compilationMode = CompilationMode.Partial(),
        iterations = ITERATIONS,
        setupBlock = {
            killProcess()
            pressHome()
            startActivityAndWait {
                it.putExtra(BenchmarkVault.EXTRA_DIRECT_VAULT, true)
                it.putExtra(BenchmarkVault.EXTRA_CALENDAR_HEADINGS, HEADINGS)
            }
            device.awaitNotebooks()
            openCalendar(BenchmarkVault.CALENDAR_VIEW_WEEK)
        },
    ) {
        repeat(PAGES) {
            val before = device.findObject(By.res(BenchmarkVault.CALENDAR_TITLE))?.text
            device.awaitSelector(By.res(BenchmarkVault.CALENDAR_NEXT), "Next week arrow").click()
            if (before != null) {
                device.wait(Until.gone(By.res(BenchmarkVault.CALENDAR_TITLE).text(before)), PAGE_SETTLE_MS)
            }
            device.waitForIdle()
        }
    }

    /** Opens Agenda › Calendar and picks the view whose segment carries [viewTag]. */
    private fun MacrobenchmarkScope.openCalendar(viewTag: String) {
        for (attempt in 1..MAX_DRAWER_ATTEMPTS) {
            if (!device.hasObject(By.text("Agenda"))) {
                device.awaitSelector(By.text("☰"), "Drawer button").click()
            }
            device.waitForIdle()
            device.awaitSelector(By.text("Agenda"), "Agenda drawer item").click()
            if (device.wait(Until.hasObject(By.res(BenchmarkVault.AGENDA_TAB_CALENDAR)), DRAWER_NAV_MS)) break
        }
        // A tap while the drawer is still closing can be dropped; retry until the toolbar shows.
        for (attempt in 1..MAX_DRAWER_ATTEMPTS) {
            device.awaitSelector(By.res(BenchmarkVault.AGENDA_TAB_CALENDAR), "Calendar tab").click()
            if (device.wait(Until.hasObject(By.res(viewTag)), DRAWER_NAV_MS)) break
        }
        device.awaitSelector(By.res(viewTag), "View segment $viewTag").click()
        device.awaitObject(BenchmarkVault.CALENDAR_PAGER, "Calendar pager")
        device.waitForIdle()
    }

    private companion object {
        const val HEADINGS = 5_000
        const val PAGES = 6
        const val ITERATIONS = 10
        const val PAGE_SETTLE_MS = 3_000L
        const val MAX_DRAWER_ATTEMPTS = 3
        const val DRAWER_NAV_MS = 5_000L

        /** Must match `projectionSection(AgendaCalendarView.MONTH)` in the app. */
        const val MONTH_SECTION = "CalendarProjection:MONTH"

        /** Must match `projectionSection(AgendaCalendarView.WEEK)` in the app. */
        const val WEEK_SECTION = "CalendarProjection:WEEK"
    }
}
