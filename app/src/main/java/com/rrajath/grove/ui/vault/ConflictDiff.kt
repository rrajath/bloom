package com.rrajath.grove.ui.vault

import com.github.difflib.DiffUtils
import com.github.difflib.UnifiedDiffUtils
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** One row of a rendered unified diff: a hunk boundary label, or a single line. */
sealed class DiffRow {
    /** [line] is the hunk's first line number in the current file. */
    data class Hunk(val line: Int) : DiffRow()
    data class Line(val prefix: Char, val text: String) : DiffRow()
}

private val HUNK_HEADER = Regex("""^@@ -\d+(?:,\d+)? \+(\d+)(?:,\d+)? @@""")

/**
 * Line diff between [current] and [copy], 5 lines of context around each hunk; empty when they
 * are the same. Its cost grows with the number of differences, so never call it on Main.
 */
internal fun computeUnifiedDiff(current: String, copy: String): ImmutableList<DiffRow> {
    val originalLines = current.lines()
    val revisedLines = copy.lines()
    val patch = DiffUtils.diff(originalLines, revisedLines)
    if (patch.deltas.isEmpty()) return persistentListOf()

    val unified = UnifiedDiffUtils.generateUnifiedDiff("current", "copy", originalLines, patch, 5)
    val rows = mutableListOf<DiffRow>()
    for (line in unified.drop(2)) { // drop the "---"/"+++" file header lines
        val hunkMatch = HUNK_HEADER.find(line)
        when {
            hunkMatch != null -> rows += DiffRow.Hunk(hunkMatch.groupValues[1].toInt())
            line.startsWith("+") -> rows += DiffRow.Line('+', line.drop(1))
            line.startsWith("-") -> rows += DiffRow.Line('-', line.drop(1))
            line.startsWith(" ") -> rows += DiffRow.Line(' ', line.drop(1))
        }
    }
    return rows.toImmutableList()
}
