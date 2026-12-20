package com.rrajath.grove.vault

import androidx.annotation.VisibleForTesting

/**
 * Vault ignore rules with gitignore semantics, as Orgzly Revived applies `.orgzlyignore`
 * (JGit's `IgnoreNode`). Answers match `git check-ignore`; the golden cases live in
 * `app/src/test/resources/ignore-fixtures.tsv` (regenerate with `scripts/gen-ignore-fixtures.sh`).
 *
 * Line syntax: blank lines and `#` lines are skipped; a leading `!` negates; `\#` and `\!`
 * stand for a literal first character; trailing spaces are dropped unless escaped with `\`;
 * a line that is only `!` is skipped. CRLF line endings and a leading byte-order mark are
 * accepted.
 *
 * Patterns: no `/` except a trailing one matches a name at any depth; a leading or middle `/`
 * anchors to the vault root; a trailing `/` matches folders only. `*`, `?` and `[...]` never
 * match `/`; a `**` segment crosses folders (a leading, trailing or middle `**` matches
 * zero or more folders, as in gitignore).
 *
 * Deciding: if any ancestor folder is ignored, the path is ignored (nothing inside an
 * excluded folder can be re-included, as in git). Otherwise the last matching rule decides.
 */
class IgnorePatterns(rulesText: String) {

    private class Rule(
        private val regex: Regex?,
        val negated: Boolean,
        private val dirOnly: Boolean,
        private val anchored: Boolean,
    ) {
        fun matches(path: String, isDir: Boolean): Boolean {
            if (regex == null) return false
            if (dirOnly && !isDir) return false
            return regex.matches(if (anchored) path else path.substringAfterLast('/'))
        }
    }

    private val rules: List<Rule> = rulesText.removePrefix(BOM)
        .split('\n')
        .mapNotNull { parseLine(it.removeSuffix("\r")) }

    /** Whether [path] (vault-relative, `/`-separated) is ignored, given whether it is a folder. */
    fun isIgnored(path: String, isDir: Boolean): Boolean {
        if (rules.isEmpty()) return false
        val clean = path.trim('/')
        if (clean.isEmpty()) return false
        var slash = clean.indexOf('/')
        while (slash >= 0) {
            if (decide(clean.substring(0, slash), isDir = true)) return true
            slash = clean.indexOf('/', slash + 1)
        }
        return decide(clean, isDir)
    }

    /**
     * [isIgnored] for a walk that has already admitted every parent folder of [path] (a
     * listing only descends into folders this answered false for): checks [path] alone,
     * one pass over the rules instead of one per parent. Gives the wrong answer for a path
     * under an ignored folder, so name-addressed calls must use [isIgnored].
     */
    fun isIgnoredUnderAdmittedParent(path: String, isDir: Boolean): Boolean =
        rules.isNotEmpty() && decide(path, isDir)

    /** Times [decide] ran; read by tests to pin the walk's cost to one pass per entry. */
    @VisibleForTesting
    internal var decideCalls = 0
        private set

    private fun decide(path: String, isDir: Boolean): Boolean {
        decideCalls++
        for (i in rules.indices.reversed()) {
            val rule = rules[i]
            if (rule.matches(path, isDir)) return !rule.negated
        }
        return false
    }

    private companion object {
        const val BOM = "\uFEFF"

        fun parseLine(raw: String): Rule? {
            if (raw.isEmpty() || raw.startsWith("#")) return null
            var line = trimTrailingSpaces(raw)
            val negated = line.startsWith("!")
            if (negated) line = line.substring(1)
            val dirOnly = line.endsWith("/")
            if (dirOnly) line = line.dropLast(1)
            if (line.isEmpty()) return null
            // A `/` at the start or in the middle anchors the pattern to the vault root.
            val anchored = line.contains('/')
            if (line.startsWith("/")) line = line.substring(1)
            return Rule(globToRegex(line), negated, dirOnly, anchored)
        }

        /** git's `trim_trailing_spaces`: drop trailing spaces that aren't escaped with `\`. */
        fun trimTrailingSpaces(line: String): String {
            var lastSpace = -1
            var i = 0
            while (i < line.length) {
                when (line[i]) {
                    ' ' -> if (lastSpace < 0) lastSpace = i
                    '\\' -> {
                        i++
                        lastSpace = -1
                    }
                    else -> lastSpace = -1
                }
                i++
            }
            return if (lastSpace >= 0) line.substring(0, lastSpace) else line
        }

        /**
         * Compiles a wildmatch pattern (git's `WM_PATHNAME` mode) to a regex, or null when the
         * pattern can never match (a trailing `\` or an unclosed `[`), as in git.
         */
        fun globToRegex(glob: String): Regex? {
            val sb = StringBuilder()
            var i = 0
            while (i < glob.length) {
                when (val ch = glob[i]) {
                    '\\' -> {
                        if (i + 1 >= glob.length) return null
                        appendLiteral(sb, glob[i + 1])
                        i += 2
                    }
                    '*' -> {
                        var j = i
                        while (j < glob.length && glob[j] == '*') j++
                        val isDouble = j - i >= 2
                        val atSegmentStart = i == 0 || glob[i - 1] == '/'
                        val atSegmentEnd = j == glob.length || glob[j] == '/'
                        if (isDouble && atSegmentStart && atSegmentEnd) {
                            if (j < glob.length) {
                                // `**/` at the start or after `/`: zero or more folders.
                                sb.append("(?:.*/)?")
                                i = j + 1
                            } else {
                                // Trailing `/**`: everything inside.
                                sb.append(".*")
                                i = j
                            }
                        } else {
                            sb.append("[^/]*")
                            i = j
                        }
                    }
                    '?' -> {
                        sb.append("[^/]")
                        i++
                    }
                    '[' -> {
                        val end = appendBracket(sb, glob, i) ?: return null
                        i = end + 1
                    }
                    else -> {
                        appendLiteral(sb, ch)
                        i++
                    }
                }
            }
            return Regex(sb.toString())
        }

        /** Appends a `[...]` class starting at [start]; returns the index of its `]`, or null if unclosed. */
        private fun appendBracket(sb: StringBuilder, glob: String, start: Int): Int? {
            var i = start + 1
            val negated = i < glob.length && (glob[i] == '!' || glob[i] == '^')
            if (negated) i++
            val body = StringBuilder()
            var first = true
            while (i < glob.length) {
                val c = glob[i]
                if (c == ']' && !first) break
                first = false
                when {
                    c == '[' && glob.startsWith("[:", i) -> {
                        val close = glob.indexOf(":]", i + 2)
                        if (close < 0) return null
                        body.append(POSIX_CLASSES[glob.substring(i + 2, close)] ?: return null)
                        i = close + 2
                    }
                    c == '\\' -> {
                        if (i + 1 >= glob.length) return null
                        appendLiteral(body, glob[i + 1])
                        i += 2
                    }
                    // A range dash: not first in the class and not right before the closing `]`.
                    c == '-' && body.isNotEmpty() && i + 1 < glob.length && glob[i + 1] != ']' -> {
                        body.append('-')
                        i++
                    }
                    else -> {
                        appendLiteral(body, c)
                        i++
                    }
                }
            }
            if (i >= glob.length) return null
            // In WM_PATHNAME mode a class never matches `/`.
            if (negated) sb.append("[^").append(body).append("/]") else sb.append("(?!/)[").append(body).append(']')
            return i
        }

        private val POSIX_CLASSES = mapOf(
            "alnum" to "\\p{Alnum}", "alpha" to "\\p{Alpha}", "blank" to " \\t", "cntrl" to "\\p{Cntrl}",
            "digit" to "0-9", "graph" to "\\p{Graph}", "lower" to "a-z", "print" to "\\p{Print}",
            "punct" to "\\p{Punct}", "space" to "\\s", "upper" to "A-Z", "xdigit" to "0-9A-Fa-f",
        )

        // Escape ASCII punctuation only: Android's ICU regex rejects `\` before a letter, and
        // needs `]` and `}` escaped where the JVM doesn't.
        private fun appendLiteral(sb: StringBuilder, c: Char) {
            if (c.code < 0x80 && !c.isLetterOrDigit()) sb.append('\\')
            sb.append(c)
        }
    }
}
