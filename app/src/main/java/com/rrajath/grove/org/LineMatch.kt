package com.rrajath.grove.org

/**
 * Where [target] starts in [lines]: at [hint] when it still matches there, else
 * at its single other occurrence. Null when [target] is empty, missing, or
 * appears more than once elsewhere.
 *
 * For acting on lines remembered from an earlier read (a capture draft, the
 * subtree an editor owns) after another writer may have moved them: a wrong
 * guess deletes the user's text, so anything ambiguous is a miss.
 */
fun findLines(lines: List<String>, target: List<String>, hint: Int): Int? {
    if (target.isEmpty()) return null
    fun matchesAt(i: Int) = i >= 0 && i + target.size <= lines.size && lines.subList(i, i + target.size) == target
    if (matchesAt(hint)) return hint
    return (0..lines.size - target.size).filter(::matchesAt).singleOrNull()
}
