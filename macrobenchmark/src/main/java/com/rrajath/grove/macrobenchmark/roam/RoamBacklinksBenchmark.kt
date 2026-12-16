package com.rrajath.grove.macrobenchmark.roam

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.rrajath.grove.macrobenchmark.BenchmarkVault
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitObject
import com.rrajath.grove.macrobenchmark.BenchmarkVault.backTo
import com.rrajath.grove.macrobenchmark.roam.RoamVault.launchRoamVault
import com.rrajath.grove.macrobenchmark.roam.RoamVault.openDeepLink
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** The app's Backlinks load section (`PerfTrace.LINKED_NOTES_BACKLINKS`). */
private const val BACKLINKS_SECTION = "LinkedNotes:backlinks"

/**
 * The steps inside one Backlinks load (`PerfTrace.LINKED_NOTES_BACKLINKS_*`), each
 * reported as its fastest occurrence in the iteration (`<label>MinMs`), like
 * the warm total: the two candidate queries, link parsing, mention matching,
 * and crumbs.
 */
private val BACKLINKS_STEPS = listOf(
    "LinkedNotes:backlinksLinkQuery" to "backlinksLinkQuery",
    "LinkedNotes:backlinksMentionQuery" to "backlinksMentionQuery",
    "LinkedNotes:backlinksLinked" to "backlinksLinked",
    "LinkedNotes:backlinksUnlinked" to "backlinksUnlinked",
    "LinkedNotes:backlinksUnlinkedDeferred" to "backlinksUnlinkedDeferred",
    "LinkedNotes:backlinksCrumbs" to "backlinksCrumbs",
)

/** How long a probe's Backlinks bar may take to show its counts; the load itself is what's measured. */
private const val BAR_TIMEOUT_MS = 30_000L

/**
 * Roam perf plan T1: open each Backlinks probe note's Outline and time the
 * Backlinks load, from a fresh process (cold) and then once more (warm).
 *
 * - `roamBacklinksFirstMs`: the first load after the note opens, cold caches.
 * - `roamBacklinksMinMs`: the fastest load in the iteration; the second open
 *   (warm) is normally that one.
 * - `roamBacklinksCount`: loads per iteration. More than 2 means the screen
 *   reloaded Backlinks on its own, which is worth a look.
 * - `backlinks<Step>MinMs`: the steps inside a load (see [BACKLINKS_STEPS]).
 *
 * Each iteration also checks the bar's counts against the manifest, so a
 * wrong count fails the run (a correctness bug, not a perf one).
 *
 * Needs a pushed vault: `scripts/perf-benchmark.sh --roam-scale 2k`.
 */
@RunWith(Parameterized::class)
class RoamBacklinksBenchmark(private val probeTitle: String) {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @OptIn(ExperimentalMetricApi::class)
    @Test
    fun openProbe() {
        val manifest = RoamVault.requireVault()
        val probe = manifest.probe(probeTitle)
        rule.measureRepeated(
            packageName = BenchmarkVault.TARGET_PACKAGE,
            metrics = listOf(
                TraceSectionMetric(BACKLINKS_SECTION, TraceSectionMetric.Mode.First, "roamBacklinks"),
                TraceSectionMetric(BACKLINKS_SECTION, TraceSectionMetric.Mode.Min, "roamBacklinks"),
                TraceSectionMetric(BACKLINKS_SECTION, TraceSectionMetric.Mode.Count, "roamBacklinks"),
            ) + BACKLINKS_STEPS.map { (section, label) -> TraceSectionMetric(section, TraceSectionMetric.Mode.Min, label) },
            compilationMode = CompilationMode.Partial(),
            iterations = ITERATIONS,
            // See ScrollBenchmark: kill in setupBlock rather than StartupMode.COLD.
            setupBlock = { launchRoamVault(manifest) },
        ) {
            openProbeAndAwaitBar(probe)
            device.backTo(BenchmarkVault.OUTLINE_LIST, BenchmarkVault.NOTEBOOKS_LIST, "Notebooks list")
            openProbeAndAwaitBar(probe)
        }
    }

    companion object {
        private const val ITERATIONS = 5

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun probes() = listOf(
            RoamVault.PROBE_LEAF,
            RoamVault.PROBE_HUB_SMALL,
            RoamVault.PROBE_HUB_MEDIUM,
            RoamVault.PROBE_HUB_LARGE,
            RoamVault.PROBE_MENTIONS_ONLY,
        )
    }
}

/**
 * Roam perf plan T1 step 4 and T3: open the Backlinks sheet of a probe with
 * many references and fling through it. `FrameTimingMetric` covers both the
 * sheet opening (building the first rows) and the scrolling.
 *
 * Needs a pushed vault: `scripts/perf-benchmark.sh --roam-scale 2k`.
 */
@RunWith(Parameterized::class)
class RoamBacklinksSheetBenchmark(private val probeTitle: String) {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun openAndScrollSheet() {
        val manifest = RoamVault.requireVault()
        val probe = manifest.probe(probeTitle)
        rule.measureRepeated(
            packageName = BenchmarkVault.TARGET_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            iterations = ITERATIONS,
            setupBlock = {
                launchRoamVault(manifest)
                openProbeAndAwaitBar(probe)
            },
        ) {
            device.findObject(By.res(BenchmarkVault.LINKED_REFS_BAR)).click()
            device.awaitObject(BenchmarkVault.LINKED_REFS_LIST, "Backlinks sheet")
            if (probe.linked == 0) {
                // Only unlinked references: switch to that tab so there is a long list to scroll.
                device.findObject(By.textStartsWith("Unlinked"))?.click()
                device.waitForIdle()
            }
            val list = device.findObject(By.res(BenchmarkVault.LINKED_REFS_LIST))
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
    }

    companion object {
        private const val ITERATIONS = 5

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun probes() = listOf(RoamVault.PROBE_HUB_LARGE, RoamVault.PROBE_MENTIONS_ONLY)
    }
}

/**
 * Opens [probe]'s Outline and waits until its Backlinks bar shows the manifest's
 * counts (or, for a probe with no references, until the screen settles).
 */
internal fun MacrobenchmarkScope.openProbeAndAwaitBar(probe: RoamVault.Probe) {
    openDeepLink(RoamVault.outlineLink(probe))
    device.awaitObject(BenchmarkVault.OUTLINE_LIST, "${probe.title} Outline")
    if (probe.linked + probe.unlinked == 0) {
        device.waitForIdle()
        return
    }
    // A zero count shows as words, not a number, so only check the non-zero ones.
    val expected = listOf(probe.linked, probe.unlinked).filter { it > 0 }
    val deadline = System.currentTimeMillis() + BAR_TIMEOUT_MS
    var shown = emptyList<Int>()
    while (System.currentTimeMillis() < deadline) {
        val bar = device.wait(Until.findObject(By.res(BenchmarkVault.LINKED_REFS_BAR)), BAR_TIMEOUT_MS)
        if (bar != null) {
            shown = barCounts(bar)
            if (shown.containsAll(expected)) return
        }
        device.waitForIdle()
    }
    error(
        "${probe.title}: Backlinks bar shows $shown within ${BAR_TIMEOUT_MS}ms, " +
            "manifest expects linked ${probe.linked}, unlinked ${probe.unlinked}",
    )
}

/** A number, grouping separators included ("1,795", "1 795"). */
private val COUNT = Regex("""\d(?:[\d,.   ]*\d)?""")

/**
 * Every number the bar shows ("897 backlinks", "1,795 unlinked"). The bar is
 * clickable, so its texts may be merged into its own node or stay on children.
 */
private fun barCounts(bar: UiObject2): List<Int> {
    val texts = listOfNotNull(bar.text, bar.contentDescription) +
        bar.findObjects(By.textContains("")).mapNotNull { it.text }
    return texts.flatMap { text ->
        COUNT.findAll(text).mapNotNull { m -> m.value.filter(Char::isDigit).toIntOrNull() }.toList()
    }
}
