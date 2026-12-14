package com.rrajath.grove.macrobenchmark.roam

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import com.rrajath.grove.macrobenchmark.BenchmarkVault
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitObject
import com.rrajath.grove.macrobenchmark.roam.RoamVault.launchRoamVault
import com.rrajath.grove.macrobenchmark.roam.RoamVault.openDeepLink
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** The app's search run section (`PerfTrace.SEARCH_QUERY`). */
private const val SEARCH_SECTION = "Search:query"

/**
 * The steps inside [SEARCH_SECTION] (`PerfTrace.SEARCH_CANDIDATES` and the rest),
 * each with its metric prefix: where a slow search spends its time.
 */
private val SEARCH_STEPS = listOf(
    "Search:firstPage" to "searchFirstPage",
    "Search:candidates" to "searchCandidates",
    "Search:match" to "searchMatch",
    "Search:group" to "searchGroup",
    "Search:names" to "searchNames",
)

/** How long a broad query's results may take to show; the search itself is what's measured. */
private const val RESULTS_TIMEOUT_MS = 30_000L

/**
 * Roam perf plan T4: run each search probe through a `bloom://search?q=` link
 * (the query lands in the field as if typed) and scroll the results.
 *
 * - `searchQueryMaxMs`: the slowest search run in the iteration, which is the
 *   query itself; the 300 ms typing debounce is not included.
 * - `searchQueryCount`: search runs per iteration (an index change while the
 *   screen is up runs it again).
 * - `FrameTimingMetric`: showing and scrolling the results.
 * - `searchFirstPageMaxMs`: from the start of the search run until its first
 *   results are on screen. On a large search that's the first page of files;
 *   `searchQueryMaxMs` still runs on until every row and the counts are built.
 * - `searchCandidatesMaxMs`, `searchMatchMaxMs`, `searchGroupMaxMs`,
 *   `searchNamesMaxMs`: the steps inside the search run (index load, match and
 *   sort, rows and snippets, file names), slowest of the iteration each.
 *
 * `zyzzyva` (one file) should cost the same at every scale; `the` matches nearly
 * every file and `ab` is too short for the trigram index, so it scans.
 *
 * Needs a pushed vault: `scripts/perf-benchmark.sh --roam-scale 2k`.
 */
@RunWith(Parameterized::class)
class RoamSearchBenchmark(private val query: String) {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @OptIn(ExperimentalMetricApi::class)
    @Test
    fun search() {
        val manifest = RoamVault.requireVault()
        rule.measureRepeated(
            packageName = BenchmarkVault.TARGET_PACKAGE,
            metrics = listOf(
                TraceSectionMetric(SEARCH_SECTION, TraceSectionMetric.Mode.Max, "searchQuery"),
                TraceSectionMetric(SEARCH_SECTION, TraceSectionMetric.Mode.Count, "searchQuery"),
                FrameTimingMetric(),
            ) + SEARCH_STEPS.map { (section, label) -> TraceSectionMetric(section, TraceSectionMetric.Mode.Max, label) },
            compilationMode = CompilationMode.Partial(),
            iterations = ITERATIONS,
            setupBlock = { launchRoamVault(manifest) },
        ) {
            openDeepLink(RoamVault.searchLink(query))
            device.awaitObject(BenchmarkVault.SEARCH_FIELD, "Search field")
            check(device.wait(Until.hasObject(By.res(BenchmarkVault.SEARCH_RESULT_ROW)), RESULTS_TIMEOUT_MS)) {
                "No results for \"$query\" within ${RESULTS_TIMEOUT_MS}ms"
            }
            val list = device.findObject(By.res(BenchmarkVault.SEARCH_RESULTS_LIST)) ?: return@measureRepeated
            list.setGestureMargin(device.displayWidth / 5)
            repeat(2) {
                list.fling(Direction.DOWN)
                device.waitForIdle()
            }
        }
    }

    companion object {
        private const val ITERATIONS = 5

        /** The manifest's search probes (fixed in the generator), a common word and a 2-letter query. */
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun queries() = listOf("zyzzyva", "marmalade", "lighthouse", "the", "ab")
    }
}
