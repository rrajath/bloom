package com.rrajath.grove.testing.invariant

import com.rrajath.grove.org.OrgHeadline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File

/**
 * The write-safety invariant over the whole corpus: every vault write path
 * ([WritePaths]) runs on every corpus file in every byte [Variant] (and, for a
 * heading path, on each sampled heading), through a real [com.rrajath.grove.vault.Vault]
 * on disk. Every byte outside what the path is allowed to change must survive,
 * including line endings, a byte-order mark, trailing whitespace, and the
 * presence or absence of a final newline.
 *
 * A failure lists each file, variant and heading that broke, with the first
 * line that differs. When a real data bug lands, add the file that triggered
 * it under `src/test/resources/write-safety/`: the corpus is only as hostile
 * as its fixtures.
 */
@RunWith(Parameterized::class)
class WritePathInvariantTest(private val path: WritePath) {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `only the intended lines change`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val failures = mutableListOf<String>()
        var checked = 0
        try {
            for (file in WriteSafetyCorpus.files) {
                for (target in targets(file)) {
                    val result = runCase(file, target, scope)
                    if (result.checked) checked++
                    result.failure?.let { failures += it }
                }
            }
        } finally {
            scope.cancel()
        }
        if (failures.isNotEmpty()) {
            fail(
                "${failures.size} case(s) of '${path.name}' changed bytes they shouldn't:\n" +
                    failures.take(MAX_REPORTED).joinToString("\n") { "  - $it" } +
                    if (failures.size > MAX_REPORTED) "\n  ... and ${failures.size - MAX_REPORTED} more" else "",
            )
        }
        assertTrue("'${path.name}' never ran on any corpus file; the path or the corpus is broken", checked > 0)
    }

    private class Result(val checked: Boolean, val failure: String?)

    /** Heading line indices to run on: all of them for the as-is file (capped), a few for the byte variants. */
    private fun targets(file: CorpusFile): List<Int?> {
        if (!path.perHeading) return listOf(null)
        val headlines = parseHeadlines(file)
        if (headlines.isEmpty()) return emptyList()
        val picked = if (file.variant == Variant.AS_IS) {
            sample(headlines, AS_IS_HEADINGS)
        } else {
            listOfNotNull(
                headlines.first(), headlines[headlines.size / 2], headlines.last(), headlines.maxByOrNull { it.level },
            ).distinct()
        }
        return picked.map { it.lineIndex }
    }

    private fun parseHeadlines(file: CorpusFile): List<OrgHeadline> =
        com.rrajath.grove.org.OrgParser.parse(file.raw.replace("\r\n", "\n")).headlines

    private fun sample(all: List<OrgHeadline>, max: Int): List<OrgHeadline> =
        if (all.size <= max) all else List(max) { all[it * (all.size - 1) / (max - 1)] }.distinct()

    private suspend fun runCase(file: CorpusFile, headingLine: Int?, scope: CoroutineScope): Result {
        // One folder, emptied per case: a fresh Vault and LineEndingFileStore each time.
        val dir = File(tmp.root, "vault").apply { deleteRecursively(); mkdirs() }
        val disk = DiskVault(dir)
        disk.put(PathRun.FILE, file.raw)
        val destRaw = file.variant.apply(PathRun.DEST_SEED)
        if (path.needsDest) disk.put(PathRun.DEST, destRaw)

        val label = "$file" + (headingLine?.let { " heading at line ${it + 1}" } ?: "")
        val doc = disk.vault.open(PathRun.FILE) ?: return Result(false, "$label: vault could not open the file")
        val h = headingLine?.let { line -> doc.headlines.firstOrNull { it.lineIndex == line } }
            ?: if (headingLine != null) return Result(false, "$label: the vault's parse lost this heading") else null

        val run = PathRun(disk, doc, h, scope)
        try {
            path.run(run)
        } catch (e: Exception) {
            return Result(true, "$label: threw ${e::class.simpleName}: ${e.message}")
        }
        if (run.skipped) return Result(false, null)

        for (moved in run.movedTo) {
            val now = disk.raw(moved) ?: return Result(true, "$label: $moved missing after the move")
            if (now != file.raw) return Result(true, "$label: moving to $moved rewrote the file's bytes")
        }
        for ((name, expect) in run.expectations) {
            val raw = if (name == PathRun.FILE) file.raw else destRaw
            val after = disk.raw(name) ?: return Result(true, "$label: $name is gone after the write")
            if (after == raw) continue // not written
            val baseline = WriteSafetyCorpus.baseline(raw, file.variant)
            WriteSafety.violation(baseline, after, expect)?.let { return Result(true, "$label, $name: $it") }
        }
        return Result(true, null)
    }

    companion object {
        private const val AS_IS_HEADINGS = 24
        private const val MAX_REPORTED = 25

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun paths(): List<WritePath> = WritePaths.all
    }
}
