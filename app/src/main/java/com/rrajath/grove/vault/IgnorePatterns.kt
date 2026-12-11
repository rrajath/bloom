package com.rrajath.grove.vault

/**
 * Directory-walk ignore patterns: one glob per line, `#` comments.
 *
 * A `!`-prefixed line re-includes what an earlier line excluded, as in
 * `.gitignore` and Orgzly's `.orgzlyignore`: the last matching line wins.
 * That makes whitelists work:
 *
 * ```
 * *
 * !todos.org
 * !*journal*
 * ```
 *
 * A directory that's never descended into can't have files re-included, so a
 * directory excluded by a line that is followed by any `!` line is still
 * walked; its files are then filtered one by one. Without `!` lines, an
 * excluded directory is skipped outright, as before.
 */
class IgnorePatterns(rulesText: String) {

    private data class Pattern(val regex: Regex, val matchesPath: Boolean, val negated: Boolean) {
        fun matches(name: String, path: String): Boolean = regex.matches(if (matchesPath) path else name)
    }

    private val patterns: List<Pattern> = rulesText.lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .mapNotNull { line ->
            val negated = line.startsWith("!")
            val glob = if (negated) line.substring(1).trim() else line
            if (glob.isEmpty()) null else Pattern(globToRegex(glob), glob.contains("/"), negated)
        }

    fun isDirIgnored(name: String, path: String): Boolean {
        val last = lastMatch(name, path) ?: return false
        if (patterns[last].negated) return false
        // A later `!` line might re-include something inside this directory: keep walking.
        return patterns.subList(last + 1, patterns.size).none { it.negated }
    }

    fun isFileIgnored(name: String, path: String): Boolean {
        val last = lastMatch(name, path) ?: return false
        return !patterns[last].negated
    }

    private fun lastMatch(name: String, path: String): Int? =
        patterns.indexOfLast { it.matches(name, path) }.takeIf { it >= 0 }

    companion object {
        private fun globToRegex(glob: String): Regex {
            val sb = StringBuilder()
            for (ch in glob) {
                when (ch) {
                    '*' -> sb.append("[^/]*")
                    '?' -> sb.append("[^/]")
                    else -> sb.append(Regex.escape(ch.toString()))
                }
            }
            return Regex(sb.toString())
        }
    }
}
