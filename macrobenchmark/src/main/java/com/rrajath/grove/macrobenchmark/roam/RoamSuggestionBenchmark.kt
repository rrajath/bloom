package com.rrajath.grove.macrobenchmark.roam

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.uiautomator.By
import com.rrajath.grove.macrobenchmark.BenchmarkVault
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitObject
import com.rrajath.grove.macrobenchmark.roam.RoamVault.launchRoamVault
import com.rrajath.grove.macrobenchmark.roam.RoamVault.openDeepLink
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The app's per-keystroke suggestion filter (`PerfTrace.LINKED_NOTES_SUGGEST_FILTER`), main thread. */
private const val FILTER_SECTION = "LinkedNotes:suggestFilter"

/** Building the suggestion index (`PerfTrace.LINKED_NOTES_SUGGEST_INDEX`), once per index snapshot. */
private const val INDEX_SECTION = "LinkedNotes:suggestIndex"

/**
 * Roam perf plan T5: open a note in Edit mode and type words that trigger the
 * link suggestion strip, one key at a time.
 *
 * The words come from the manifest's suggestion strip probes: the most common
 * 3-letter match (fills 30 chips and stops early), the rarest (scans nearly the
 * whole index) and [RoamVault.NO_MATCH_WORD] (scans all of it on every key).
 *
 * - `suggestFilterMaxMs` / `SumMs` / `Count` (Sum mode reports the count too): the per-keystroke filter. Each
 *   run blocks the main thread, so Max is the number to keep under a frame.
 * - `suggestIndexFirstMs`: building the index the first time the editor needs it.
 * - `FrameTimingMetric`: typing jank, plus the editor opening.
 *
 * It types under Probe Leaf's first heading (the intro editor has no strip). Those words name no note, so they never
 * change a probe's counts, but auto-save may write them to the pushed vault;
 * `perf-benchmark.sh --roam-scale` pushes a fresh copy every run.
 *
 * Needs a pushed vault: `scripts/perf-benchmark.sh --roam-scale 2k`.
 */
@RunWith(JUnit4::class)
class RoamSuggestionBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @OptIn(ExperimentalMetricApi::class)
    @Test
    fun typeWithSuggestions() {
        val manifest = RoamVault.requireVault()
        val probe = manifest.probe(RoamVault.PROBE_LEAF)
        val editLink = RoamVault.editFirstHeadingLink(manifest, probe)
        val words = listOf(
            manifest.suggestionWords.first(),
            manifest.suggestionWords.last(),
            RoamVault.NO_MATCH_WORD,
            manifest.suggestionWords.first(),
            RoamVault.NO_MATCH_WORD,
        )
        rule.measureRepeated(
            packageName = BenchmarkVault.TARGET_PACKAGE,
            metrics = listOf(
                TraceSectionMetric(FILTER_SECTION, TraceSectionMetric.Mode.Max, "suggestFilter"),
                TraceSectionMetric(FILTER_SECTION, TraceSectionMetric.Mode.Sum, "suggestFilter"),
                TraceSectionMetric(INDEX_SECTION, TraceSectionMetric.Mode.First, "suggestIndex"),
                FrameTimingMetric(),
            ),
            compilationMode = CompilationMode.Partial(),
            iterations = ITERATIONS,
            setupBlock = { launchRoamVault(manifest) },
        ) {
            openDeepLink(editLink)
            device.awaitObject(BenchmarkVault.EDIT_NOTE_FIELD, "Probe Leaf heading editor")
            // Tap below the last line: the cursor lands at the end of the text, on body text.
            val field = device.findObject(By.res(BenchmarkVault.EDIT_NOTE_FIELD))
            val bounds = field.visibleBounds
            device.click(bounds.centerX(), bounds.bottom - bounds.height() / 10)
            device.waitForIdle()
            device.pressEnter()
            for (word in words) {
                // One key per call, at roughly typing speed, so each key is its own text change.
                for (ch in word) device.executeShellCommand("input text $ch")
                device.executeShellCommand("input keyevent KEYCODE_SPACE")
            }
            device.waitForIdle()
        }
    }

    private companion object {
        const val ITERATIONS = 5
    }
}
