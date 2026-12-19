package com.rrajath.grove.macrobenchmark.roam

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.rrajath.grove.macrobenchmark.BenchmarkVault
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitObject
import com.rrajath.grove.macrobenchmark.roam.RoamVault.launchRoamVault
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Sorting the node index into sections (`PerfTrace.LINKED_NOTES_LOOKUP_SECTIONS`). */
private const val SECTIONS_SECTION = "LinkedNotes:lookupSections"

/** One sheet state: Recent plus the query filter (`PerfTrace.LINKED_NOTES_LOOKUP_FILTER`). */
private const val FILTER_SECTION = "LinkedNotes:lookupFilter"

/** The dock's start slot; `EXTRA_ROAM` puts Linked Notes Lookup there. */
private const val DOCK_LOOKUP = "dock_linked_notes_lookup"
private const val LOOKUP_LIST = "linked_notes_lookup_list"

/** Typed one key at a time, as a user would; it matches the generator's "Probe …" nodes. */
private const val QUERY = "probe"

/** How long the first sections may take to show on a large vault; the build itself is measured. */
private const val LIST_TIMEOUT_MS = 30_000L

/**
 * Task 5.4 (`configurable-notebooks-dock`): open the Linked Notes Lookup sheet
 * from the Notebooks dock on a Roam perf vault, then type a query.
 *
 * - `lookupSectionsMaxMs`: sorting every node into the folder and Dailies
 *   sections, once per sheet opening.
 * - `lookupFilterMaxMs` / `lookupFilterCount`: the slowest state build and how
 *   many ran (one per keystroke, plus Recent and the first state).
 * - `FrameTimingMetric`: the sheet sliding up with the keyboard, and the list
 *   redrawing as the query narrows it.
 *
 * Run with `scripts/perf-benchmark.sh --roam-scale 10k`, which picks up every
 * benchmark in this package and pushes the vault first.
 */
@RunWith(JUnit4::class)
class RoamLookupBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @OptIn(ExperimentalMetricApi::class)
    @Test
    fun openAndType() {
        val manifest = RoamVault.requireVault()
        rule.measureRepeated(
            packageName = BenchmarkVault.TARGET_PACKAGE,
            metrics = listOf(
                TraceSectionMetric(SECTIONS_SECTION, TraceSectionMetric.Mode.Max, "lookupSections"),
                TraceSectionMetric(FILTER_SECTION, TraceSectionMetric.Mode.Max, "lookupFilter"),
                TraceSectionMetric(FILTER_SECTION, TraceSectionMetric.Mode.Count, "lookupFilter"),
                FrameTimingMetric(),
            ),
            compilationMode = CompilationMode.Partial(),
            iterations = ITERATIONS,
            setupBlock = { launchRoamVault(manifest) },
        ) {
            device.awaitObject(DOCK_LOOKUP, "Lookup dock button")
            device.findObject(By.res(DOCK_LOOKUP)).click()
            check(device.wait(Until.hasObject(By.res(LOOKUP_LIST)), LIST_TIMEOUT_MS)) {
                "The Lookup sheet's list never appeared within ${LIST_TIMEOUT_MS}ms"
            }
            // The sheet focuses its search field on open, so keys go straight in.
            QUERY.forEach { ch ->
                device.executeShellCommand("input text $ch")
                device.waitForIdle()
            }
            check(device.wait(Until.hasObject(By.textContains("Probe")), LIST_TIMEOUT_MS)) {
                "No \"$QUERY\" rows in the Lookup sheet within ${LIST_TIMEOUT_MS}ms"
            }
        }
    }

    private companion object {
        const val ITERATIONS = 5
    }
}
