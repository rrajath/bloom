package com.rrajath.grove.vault

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Every row of `ignore-fixtures.tsv` is an answer from `git check-ignore`
 * (see `scripts/gen-ignore-fixtures.sh`); [IgnorePatterns.isIgnored] must agree on all of them.
 */
class IgnorePatternsGitParityTest {

    private data class Row(val case: String, val rules: String, val path: String, val isDir: Boolean, val expected: Boolean)

    private fun rows(): List<Row> {
        val text = javaClass.classLoader!!.getResourceAsStream("ignore-fixtures.tsv")!!
            .bufferedReader(Charsets.UTF_8).readText()
        return text.lines()
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .drop(1) // header
            .map { line ->
                val cols = line.split('\t')
                check(cols.size == 5) { "bad fixture row: $line" }
                Row(cols[0], unescape(cols[1]), unescape(cols[2]), cols[3].toBooleanStrict(), cols[4].toBooleanStrict())
            }
    }

    @Test
    fun `matcher agrees with git check-ignore on every fixture row`() {
        val rows = rows()
        assertTrue("fixture looks truncated: ${rows.size} rows", rows.size >= 100)
        val mismatches = rows.filter { IgnorePatterns(it.rules).isIgnored(it.path, it.isDir) != it.expected }
        if (mismatches.isNotEmpty()) {
            fail(
                "${mismatches.size} of ${rows.size} rows disagree with git:\n" +
                    mismatches.joinToString("\n") {
                        "  ${it.case}: rules=${it.rules.quoted()} path=${it.path.quoted()} isDir=${it.isDir} " +
                            "git=${it.expected}"
                    },
            )
        }
    }

    @Test
    fun `the walk's leaf-only check agrees with git wherever a walk would reach the path`() {
        // A listing reaches a path only when no parent folder is ignored; there the leaf
        // check alone must give git's answer.
        var reached = 0
        for (row in rows()) {
            val patterns = IgnorePatterns(row.rules)
            val parents = row.path.trim('/').split('/').dropLast(1)
                .runningReduce { acc, seg -> "$acc/$seg" }
            if (parents.any { patterns.isIgnored(it, isDir = true) }) continue
            reached++
            assertTrue(
                "${row.case} ${row.path}",
                patterns.isIgnoredUnderAdmittedParent(row.path.trim('/'), row.isDir) == row.expected,
            )
        }
        assertTrue("fixture should have reachable rows: $reached", reached >= 100)
    }

    private fun String.quoted() = "\"" + replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r") + "\""

    private fun unescape(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '\\') {
                sb.append(c)
                i++
                continue
            }
            when (s[i + 1]) {
                'n' -> sb.append('\n')
                'r' -> sb.append('\r')
                't' -> sb.append('\t')
                '\\' -> sb.append('\\')
                'u' -> {
                    sb.append(s.substring(i + 2, i + 6).toInt(16).toChar())
                    i += 4
                }
                else -> error("bad escape in fixture: $s")
            }
            i += 2
        }
        return sb.toString()
    }
}
