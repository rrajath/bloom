package com.rrajath.grove.macrobenchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitNotebooks
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitSelector
import com.rrajath.grove.macrobenchmark.BenchmarkVault.withSeededVault
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold start of the share sheet, for a link shared from another app
 * (PERFORMANCE_AUDIT_2026-12-08 #2, data item D6). A share often starts the process,
 * and the sheet's code is a separate entry point from MainActivity's startup.
 *
 * `timeToInitialDisplayMs` times only the transparent activity's first frame; the
 * sheet composes and slides up in its own dialog window, so its cost shows in the
 * frame metrics (`frameDurationCpuMs`, `frameOverrunMs`) of the open animation.
 *
 * Each iteration first opens the app once to seed and select the vault (the sheet
 * needs one), then kills the process, so the measured launch is cold.
 *
 * Run one mode: `./gradlew :macrobenchmark:connectedBenchmarkReleaseAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=com.rrajath.grove.macrobenchmark.ShareSheetStartupBenchmark#coldBaselineProfile`
 */
@RunWith(AndroidJUnit4::class)
class ShareSheetStartupBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test fun coldNone() = share(CompilationMode.None())

    @Test fun coldBaselineProfile() = share(CompilationMode.Partial(BaselineProfileMode.Require))

    @Test fun coldFull() = share(CompilationMode.Full())

    private fun share(compilationMode: CompilationMode) = rule.measureRepeated(
        packageName = BenchmarkVault.TARGET_PACKAGE,
        metrics = listOf(StartupTimingMetric(), FrameTimingMetric()),
        compilationMode = compilationMode,
        startupMode = StartupMode.COLD,
        iterations = 10,
        setupBlock = {
            pressHome()
            startActivityAndWait { it.withSeededVault() }
            device.awaitNotebooks()
            pressHome()
            killProcess()
        },
    ) {
        // Not startActivityAndWait: it waits for frames from the activity's own window,
        // and this transparent activity draws only the sheet's dialog window, so the
        // wait never confirms. StartupTimingMetric reads the launch from the system trace.
        device.executeShellCommand(BenchmarkVault.SHARE_AM_START)
        device.awaitSelector(By.res(SHARE_SHEET), "Share sheet")
        // The slide-up animation's frames are the jank a cold first open shows.
        device.waitForIdle()
    }

    private companion object {
        const val SHARE_SHEET = "share_sheet"
    }
}
