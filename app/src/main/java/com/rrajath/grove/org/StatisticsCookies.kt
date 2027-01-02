package com.rrajath.grove.org

/**
 * Heading statistics cookies (`[/]`, `[1/2]`, `[%]`, `[50%]`). Their numbers
 * change as subtasks do, so they are not part of which heading a title names.
 */
object StatisticsCookies {

    private val COOKIE = Regex("""\[(?:[0-9]*%|[0-9]*/[0-9]*)\]""")

    // Text Org reads literally: a cookie inside a link or verbatim/code is prose.
    private val LITERAL = Regex("""\[\[.*?\]\]|(?<![\p{L}\p{N}])([=~])(?=\S)(?:.*?\S)??\1(?![\p{L}\p{N}])""")

    /** Where the cookies sit in [title], in order. */
    fun ranges(title: String): List<IntRange> {
        if ('[' !in title) return emptyList()
        val cookies = COOKIE.findAll(title).map { it.range }.toList()
        // Most titles with a `[` (links, checkboxes) hold no cookie: skip the costlier LITERAL pass.
        if (cookies.isEmpty()) return cookies
        val literal = LITERAL.findAll(title).map { it.range }.toList()
        return cookies.filter { cookie -> literal.none { cookie.first >= it.first && cookie.last <= it.last } }
    }

    /**
     * Whether a heading line of the file [text] may hold a cookie. It never
     * misses one that [ranges] finds in a heading's title, but it can say yes
     * for a cookie Org reads literally. Body lines aren't read, so a file can
     * skip parsing without a regex pass over all its text.
     */
    fun mayBeInHeadings(text: String): Boolean {
        var start = 0
        while (start < text.length) {
            val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
            if (text[start] == '*') {
                val open = text.indexOf('[', start)
                if (open in start until end && COOKIE.find(text.substring(open, end)) != null) return true
            }
            start = end + 1
        }
        return false
    }

    /** [title] without its cookies and the space around them: what titles are compared by. */
    fun strip(title: String): String = remove(title, separator = null)

    /**
     * [strip] for a `/`-joined outline path, where each cookie's own `/` would
     * otherwise read as a level break.
     */
    fun stripPath(path: String): String = remove(path, separator = '/')

    private fun remove(text: String, separator: Char?): String {
        val cookies = ranges(text)
        if (cookies.isEmpty()) return text
        val out = StringBuilder(text)
        for (range in cookies.asReversed()) {
            var start = range.first
            var end = range.last + 1
            while (start > 0 && out[start - 1].isWhitespace()) start--
            while (end < out.length && out[end].isWhitespace()) end++
            val atEdge = start == 0 || end == out.length ||
                out[start - 1] == separator || out[end] == separator
            out.replace(start, end, if (atEdge) "" else " ")
        }
        return out.toString()
    }
}

/** Whether two heading titles name the same heading; statistics cookies don't count. */
fun sameTitle(a: String, b: String): Boolean =
    a == b || StatisticsCookies.strip(a) == StatisticsCookies.strip(b)

/**
 * [sameTitle] against a fixed [wanted] title, stripped once: for matching it
 * against many headings in a loop. `sameTitleAs(w)(t) == sameTitle(t, w)`.
 */
fun sameTitleAs(wanted: String): (String) -> Boolean {
    val stripped = StatisticsCookies.strip(wanted)
    return { it == wanted || StatisticsCookies.strip(it) == stripped }
}
