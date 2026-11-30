package com.rrajath.grove.macrobenchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitNotebooks
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitObject
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitSelector
import com.rrajath.grove.macrobenchmark.BenchmarkVault.withSeededVault
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The clock perf gate: scroll-jank on Outline, Read and Agenda with one clock
 * running, on the clocked synthetic vault (`grove_test_clock`). Run it before
 * and after adding live clock UI to those screens and compare
 * `frameDurationCpuMs` / `frameOverrunMs`.
 *
 * Run: `./gradlew :macrobenchmark:connectedBenchmarkReleaseAndroidTest
 *   -Pandroid.testInstrumentationRunnerArguments.class=com.rrajath.grove.macrobenchmark.ClockScrollBenchmark`
 */
@RunWith(AndroidJUnit4::class)
class ClockScrollBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun scrollOutlineClocked() = measureScroll(BenchmarkVault.OUTLINE_LIST) {
        openBigOutline()
    }

    @Test
    fun scrollReadClocked() = measureScroll(BenchmarkVault.READ_NOTE_SCROLL) {
        openBigOutline()
        device.awaitSelector(By.text(CLOCKED_HEADING), "Clocked heading").click()
        device.awaitObject(BenchmarkVault.READ_NOTE_SCROLL, "Read note")
    }

    @Test
    fun scrollAgendaClocked() = measureScroll(BenchmarkVault.AGENDA_LIST) {
        for (attempt in 1..MAX_DRAWER_ATTEMPTS) {
            if (!device.hasObject(By.text("Agenda"))) {
                device.awaitSelector(By.text("☰"), "Drawer button").click()
            }
            device.waitForIdle()
            Thread.sleep(DRAWER_SETTLE_MS)
            device.awaitSelector(By.text("Agenda"), "Agenda drawer item").click()
            if (device.wait(Until.hasObject(By.res(BenchmarkVault.AGENDA_LIST)), DRAWER_NAV_MS)) break
        }
        device.awaitObject(BenchmarkVault.AGENDA_LIST, "Agenda list")
    }

    private fun measureScroll(listRes: String, open: MacrobenchmarkScope.() -> Unit) = rule.measureRepeated(
        packageName = BenchmarkVault.TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        iterations = ITERATIONS,
        // See ScrollBenchmark: kill in setupBlock rather than StartupMode.COLD.
        setupBlock = {
            killProcess()
            pressHome()
            startActivityAndWait { it.withSeededVault(VAULT_SIZE, clock = true) }
            device.awaitNotebooks()
            open()
        },
    ) {
        device.awaitObject(listRes, listRes)
        val list = device.findObject(By.res(listRes))
        list.setGestureMargin(device.displayWidth / 5)
        repeat(3) {
            list.fling(Direction.DOWN)
            device.waitForIdle()
        }
        repeat(3) {
            list.fling(Direction.UP)
            device.waitForIdle()
        }
    }

    private fun MacrobenchmarkScope.openBigOutline() {
        device.awaitSelector(By.desc(BIG_OUTLINE_ROW), "Big Outline notebook").click()
        device.awaitObject(BenchmarkVault.OUTLINE_LIST, "Outline list")
    }

    private companion object {
        const val VAULT_SIZE = 60
        const val ITERATIONS = 10
        const val CLOCKED_HEADING = "Clocked heading"
        const val MAX_DRAWER_ATTEMPTS = 3
        const val DRAWER_NAV_MS = 5_000L
        const val DRAWER_SETTLE_MS = 600L
        val BIG_OUTLINE_ROW: java.util.regex.Pattern = java.util.regex.Pattern.compile("(?i)big[ -]outline(\\.org)?")
    }
}
