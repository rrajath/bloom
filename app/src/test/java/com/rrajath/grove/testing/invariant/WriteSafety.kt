package com.rrajath.grove.testing.invariant

/**
 * What a write may do to one file, in line indices of the file as it was
 * before the write. Lines are the raw file split on `\n` only, so a `\r`, a
 * byte-order mark, trailing whitespace, tabs and the presence or absence of a
 * final newline are all part of a line and all have to survive.
 */
sealed interface Expect {
    /**
     * Every line outside [range] (half-open, `start until end`) is byte-identical
     * and in place. Lines may be inserted at either edge of [range].
     */
    data class Within(val range: IntRange) : Expect

    /**
     * Nothing is removed or changed: the write only adds one contiguous block of
     * lines, at a point inside [range] (inclusive of both edges; null = anywhere).
     */
    data class Insertion(val range: IntRange? = null) : Expect

    /** The file is byte-identical after the write. */
    data object Unchanged : Expect
}

/**
 * The write-safety invariant: compares a file's raw text before and after a
 * write and reports any byte that changed outside what [Expect] allows. Pure
 * text in, message out, so the harness self-test ([WriteSafetyTest]) can pin
 * exactly what it catches.
 */
object WriteSafety {

    private const val BOM = "\uFEFF"

    /** A description of the first violation, or null when [after] honours [expect]. */
    fun violation(before: String, after: String, expect: Expect): String? {
        if (before == after) return null
        // A byte-order mark belongs to the file, not to line 0: it must stay
        // first (or stay absent), and an insert at line 0 goes after it.
        val bom = before.startsWith(BOM)
        if (bom != after.startsWith(BOM)) {
            return if (bom) "the byte-order mark was dropped" else "a byte-order mark was added"
        }
        val body = before.removePrefix(BOM)
        // An empty file has no lines to protect; any write to it is an insertion.
        if (body.isEmpty() && expect != Expect.Unchanged) return null
        val b = body.split("\n")
        val a = after.removePrefix(BOM).split("\n")
        // A file without a final newline ends in an unterminated line. Anything
        // appended after it has to give it a terminator, which in a CRLF file is
        // a `\r` the line didn't have. That is the only edit a write may make to
        // a line it didn't own, and only when it was allowed to write at EOF.
        val unterminatedTail = !body.endsWith("\n")
        val p = commonPrefix(b, a, unterminatedTail)
        val s = commonSuffix(b, a)
        return when (expect) {
            Expect.Unchanged -> "expected no change, ${firstDiff(b, a, p)}"
            is Expect.Within -> {
                val start = expect.range.first
                val end = expect.range.last + 1
                // An unterminated last line credited in the prefix still has to
                // pass the suffix check, which fails unless the range reaches EOF.
                when {
                    p < start -> "changed line ${p + 1} above the allowed lines ${start + 1}..$end: " +
                        firstDiff(b, a, p)
                    s < b.size - end -> {
                        val line = b.size - s - 1
                        "changed line ${line + 1} below the allowed lines ${start + 1}..$end: " +
                            describe(b.getOrNull(line), a.getOrNull(a.size - s - 1))
                    }
                    else -> null
                }
            }
            is Expect.Insertion -> {
                val from = maxOf(expect.range?.first ?: 0, b.size - s)
                val to = minOf(expect.range?.let { it.last + 1 } ?: b.size, p)
                when {
                    a.size < b.size -> "expected a pure insertion but the file lost ${b.size - a.size} line(s): " +
                        firstDiff(b, a, p)
                    p + s < b.size -> "expected a pure insertion but existing lines changed: ${firstDiff(b, a, p)}"
                    from > to -> "insertion landed outside the allowed lines " +
                        "${(expect.range?.first ?: 0) + 1}..${expect.range?.let { it.last + 1 } ?: b.size}: " +
                        firstDiff(b, a, p)
                    else -> null
                }
            }
        }
    }

    private fun commonPrefix(b: List<String>, a: List<String>, unterminatedTail: Boolean): Int {
        val n = minOf(b.size, a.size)
        var i = 0
        while (i < n && b[i] == a[i]) i++
        // The unterminated last line gained the terminator the rest of the file uses.
        if (i == b.size - 1 && i < a.size - 1 && unterminatedTail && a[i] == b[i] + "\r") i++
        return i
    }

    private fun commonSuffix(b: List<String>, a: List<String>): Int {
        val n = minOf(b.size, a.size)
        var i = 0
        while (i < n && b[b.size - 1 - i] == a[a.size - 1 - i]) i++
        return i
    }

    private fun firstDiff(b: List<String>, a: List<String>, at: Int): String =
        "line ${at + 1} ${describe(b.getOrNull(at), a.getOrNull(at))}"

    private fun describe(before: String?, after: String?): String =
        "was ${before?.let(::show) ?: "<end of file>"}, now ${after?.let(::show) ?: "<end of file>"}"

    /** [line] quoted with its invisible characters spelled out. */
    fun show(line: String): String = buildString {
        append('"')
        val shown = if (line.length > 120) line.take(117) + "..." else line
        for (c in shown) {
            when (c) {
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '﻿' -> append("<BOM>")
                '"' -> append("\\\"")
                else -> append(c)
            }
        }
        append('"')
    }
}
