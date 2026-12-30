package com.rrajath.grove.org

/**
 * Brings heading statistics cookies up to date after an action, counting as
 * Org does: a heading's direct children with a TODO keyword, or else the
 * top-level checkboxes in its own body, as `:COOKIE_DATA:` may override.
 *
 * Only cookies whose counts the action changed are rewritten, so a cookie that
 * was already out of date elsewhere stays as it is. Only cookie text inside
 * heading lines changes, so line numbers stay valid.
 */
object CookieRecount {

    /** [afterText] with its cookies recounted against [before], the file as the action found it. */
    fun recount(before: OrgDocument, afterText: String): String {
        if (StatisticsCookies.ranges(afterText).isEmpty()) return afterText
        return recountedText(before, OrgParser.parse(afterText, before.keywords)) ?: afterText
    }

    /** [recount] for an [after] that is already parsed; returned as it is when no cookie changes. */
    fun recount(before: OrgDocument, after: OrgDocument): OrgDocument =
        recountedText(before, after)?.let { OrgParser.parse(it, after.keywords) } ?: after

    private fun recountedText(before: OrgDocument, after: OrgDocument): String? {
        val current = tallies(after)
        if (current.isEmpty()) return null

        val changed = changedTallies(tallies(before), current)
        if (changed.isEmpty()) return null

        val lines = after.lines.toMutableList()
        for (tally in changed) lines[tally.lineIndex] = rewrite(lines[tally.lineIndex], tally)
        return lines.joinToString("\n").takeIf { it != after.text }
    }

    private data class Item(val text: String, val done: Boolean)

    private class Tally(
        val lineIndex: Int,
        /** Level and cookie-free title path: how the heading is found again. */
        val path: Pair<Int, List<String>>,
        val items: List<Item>,
    ) {
        val title get() = path.second.last()
        val total = items.size
        val done = items.count { it.done }

        fun sameCounts(other: Tally) = total == other.total && done == other.done
    }

    /**
     * The entries of [after] whose counts differ from the heading they were
     * before: found by [Tally.path], then by title (moved), then by the items
     * counted (renamed). One found by neither is new, and is only filled when
     * it has something to count.
     */
    private fun changedTallies(before: List<Tally>, after: List<Tally>): List<Tally> {
        val byPath = HashMap<Pair<Int, List<String>>, ArrayDeque<Tally>>()
        before.forEach { byPath.getOrPut(it.path) { ArrayDeque() }.add(it) }

        val changed = mutableListOf<Tally>()
        val unmatched = mutableListOf<Tally>()
        for (tally in after) {
            val was = byPath[tally.path]?.removeFirstOrNull()
            if (was == null) unmatched.add(tally) else if (!tally.sameCounts(was)) changed.add(tally)
        }
        if (unmatched.isEmpty()) return changed

        val left = byPath.values.flatten()
        val byTitle = left.groupByTo(HashMap()) { it.title }
        val byItems = left.filter { it.total > 0 }.groupByTo(HashMap()) { it.items }
        for (tally in unmatched) {
            val moved = byTitle[tally.title]
            val was = moved?.firstOrNull { it.sameCounts(tally) } ?: moved?.firstOrNull()
                ?: byItems[tally.items]?.firstOrNull()
            if (was != null) {
                byTitle[was.title]?.remove(was)
                byItems[was.items]?.remove(was)
                if (!tally.sameCounts(was)) changed.add(tally)
            } else if (tally.total > 0) {
                changed.add(tally)
            }
        }
        return changed
    }

    /** One entry per heading of [doc] that has a cookie Bloom counts. */
    private fun tallies(doc: OrgDocument): List<Tally> {
        val result = mutableListOf<Tally>()
        // Ancestors of the current heading: level, cookie-free title, effective COOKIE_DATA.
        val stack = ArrayDeque<Triple<Int, String, String?>>()
        for (h in doc.headlines) {
            while (stack.isNotEmpty() && stack.last().first >= h.level) stack.removeLast()
            val own = h.cookieData()
            val inherited = own ?: stack.lastOrNull()?.third
            val title = StatisticsCookies.strip(h.title)
            stack.addLast(Triple(h.level, title, inherited))
            if (StatisticsCookies.ranges(h.title).isEmpty()) continue
            if (inherited != null && inherited.hasWord("recursive")) continue
            result.add(Tally(h.lineIndex, h.level to stack.map { it.second }, countedItems(doc, h, own.orEmpty())))
        }
        return result
    }

    private fun OrgHeadline.cookieData(): String? =
        properties.entries.firstOrNull { it.key.equals("COOKIE_DATA", ignoreCase = true) }?.value

    private fun String.hasWord(word: String) = split(' ', '\t').any { it.equals(word, ignoreCase = true) }

    private fun countedItems(doc: OrgDocument, h: OrgHeadline, cookieData: String): List<Item> {
        if (!cookieData.hasWord("checkbox")) {
            val tasks = doc.directChildren(h).mapNotNull { child ->
                child.keyword?.let { Item(StatisticsCookies.strip(child.title), doc.keywords.isDone(it)) }
            }
            if (tasks.isNotEmpty() || cookieData.hasWord("todo")) return tasks
        }
        return checkboxes(doc.bodyOf(h))
    }

    private val LIST_ITEM =
        Regex("""^([ \t]*)(?:[-+]|(?<=[ \t])\*|[0-9]+[.)])(?:[ \t]+(.*))?$""")
    private val BOX = Regex("""^(?:\[@[0-9]+\][ \t]*)?\[([ X-])\](?:[ \t]+(.*))?$""")

    /** Blocks whose text Org does not read as lists. */
    private val LITERAL_BLOCKS = setOf("src", "example", "export", "comment", "verse")

    /** The top-level checkbox items of every list in [body]. */
    private fun checkboxes(body: List<String>): List<Item> {
        val items = mutableListOf<Item>()
        val closing = BlockScan.closingLines(body)
        // Indents of the list items the current line sits inside.
        val open = ArrayDeque<Int>()
        var blanks = 0
        var i = 0
        while (i < body.size) {
            val line = body[i].trimEnd()
            if (line.isEmpty()) {
                // One blank line stays inside a list; two end it.
                if (++blanks >= 2) open.clear()
                i++
                continue
            }
            blanks = 0
            val indent = line.indexOfFirst { !it.isWhitespace() }
            while (open.isNotEmpty() && open.last() >= indent) open.removeLast()
            val block = closing[i].takeIf { it >= 0 }
                ?.let { BlockScan.BEGIN.matchEntire(line)?.groupValues?.get(1)?.lowercase() }
            if (block != null && block in LITERAL_BLOCKS) {
                i = closing[i] + 1
                continue
            }
            LIST_ITEM.matchEntire(line)?.let { item ->
                if (open.isEmpty()) {
                    BOX.matchEntire(item.groupValues[2])?.let {
                        items.add(Item(it.groupValues[2], it.groupValues[1] == "X"))
                    }
                }
                open.addLast(indent)
            }
            i++
        }
        return items
    }

    private fun rewrite(line: String, tally: Tally): String {
        val out = StringBuilder(line)
        for (range in StatisticsCookies.ranges(line).asReversed()) {
            val cookie = if (line[range.last - 1] == '%') {
                "[${tally.done * 100 / maxOf(tally.total, 1)}%]"
            } else {
                "[${tally.done}/${tally.total}]"
            }
            out.replace(range.first, range.last + 1, cookie)
        }
        return out.toString()
    }
}
