package com.rrajath.grove.org

/**
 * The `#+BEGIN_x` / `#+END_x` block markers, shared by [BlockParser] (Read
 * mode), [OrgMutations] (the block editor's range) and [OrgClock] (skipping
 * `CLOCK:` text inside blocks), so the three agree on what a marker line is.
 * Both markers are anchored at the line start (after indentation) and
 * case-insensitive in their `BEGIN_` / `END_` part.
 */
internal object BlockScan {
    /** `#+BEGIN_<type>`; group 1 is the type, group 2 the trailing text (SRC language, switches). */
    val BEGIN = Regex("""^\s*#\+(?i:BEGIN_)(\S+)(.*)$""")

    /** `#+END_<type>`; group 1 is the type. */
    val END = Regex("""^\s*#\+(?i:END_)(\S+)\s*$""")

    /**
     * Any standalone `#+KEYWORD:` line (`#+CAPTION:`, `#+NAME:`, `#+ATTR_HTML:`,
     * `#+TBLFM:`, a custom keyword, …): anything that isn't a block marker.
     */
    val KEYWORD = Regex("""^\s*#\+(?!(?i:BEGIN_|END_))[A-Za-z][\w-]*:.*$""")

    /**
     * For every `#+BEGIN_x` line in [lines], the line of the `#+END_x` that
     * closes it (same type, case-insensitive), or -1 when it is unterminated.
     * Lines that aren't a `#+BEGIN_` are -1 too. A block never runs past a
     * line where [isBoundary] holds (a heading), the way org-element ends every
     * element at the next heading.
     *
     * One backward pass that remembers, per block type, the nearest `#+END_`
     * below: O(lines), so a file full of unterminated `#+BEGIN_` lines costs no
     * more than any other. [onVisit] sees each line index once (tests count them).
     */
    fun closingLines(
        lines: List<String>,
        isBoundary: (Int) -> Boolean = { false },
        onVisit: (Int) -> Unit = {},
    ): IntArray {
        val closing = IntArray(lines.size) { -1 }
        val nearestEnd = HashMap<String, Int>()
        for (i in lines.indices.reversed()) {
            onVisit(i)
            if (isBoundary(i)) {
                nearestEnd.clear()
                continue
            }
            val line = lines[i]
            if (!line.trimStart().startsWith("#+")) continue
            val end = END.matchEntire(line)
            if (end != null) {
                nearestEnd[end.groupValues[1].lowercase()] = i
                continue
            }
            BEGIN.matchEntire(line)?.let { m -> closing[i] = nearestEnd[m.groupValues[1].lowercase()] ?: -1 }
        }
        return closing
    }
}
