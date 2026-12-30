package com.rrajath.grove.org

/** A line a recount rewrote: line [index] of a buffer read [old] and now reads [new]. */
data class LineChange(val index: Int, val old: String, val new: String)

/**
 * The lines that differ between [before] and [after], which have the same line
 * count, indexed from line [start] (where the edited buffer sits in the file).
 */
fun lineChanges(before: String, after: String, start: Int): List<LineChange> {
    if (before == after) return emptyList()
    val old = before.split("\n")
    return after.split("\n").mapIndexedNotNull { i, line ->
        old.getOrNull(i)?.takeIf { it != line }?.let { LineChange(i - start, it, line) }
    }
}

/**
 * This buffer with [changes] applied: each at its own line, or, when typing has
 * moved it since, at the first line that still reads as it did. A change whose
 * line is gone (or lies outside the buffer) is dropped.
 */
fun String.withChanges(changes: List<LineChange>): String {
    if (changes.isEmpty()) return this
    val lines = split("\n").toMutableList()
    for (change in changes) {
        val at = if (lines.getOrNull(change.index) == change.old) change.index else lines.indexOf(change.old)
        if (at >= 0) lines[at] = change.new
    }
    return lines.joinToString("\n")
}

/**
 * Where [cursor] in [before] belongs in [after] when only the text within lines
 * changed, as a recount does; the offset is just clamped otherwise.
 */
fun cursorAfterLineEdits(before: String, after: String, cursor: Int): Int {
    val old = before.split("\n")
    val new = after.split("\n")
    if (old.size != new.size) return cursor.coerceAtMost(after.length)
    var oldStart = 0
    var newStart = 0
    var i = 0
    while (i < old.lastIndex && cursor > oldStart + old[i].length) {
        oldStart += old[i].length + 1
        newStart += new[i].length + 1
        i++
    }
    val column = cursor - oldStart
    val same = old[i].commonPrefixWith(new[i]).length
    val moved = if (column <= same) column else (column + new[i].length - old[i].length).coerceAtLeast(same)
    return newStart + moved.coerceIn(0, new[i].length)
}
