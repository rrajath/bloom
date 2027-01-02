package com.rrajath.grove.capture

import com.rrajath.grove.R
import com.rrajath.grove.org.CookieRecount
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.findLines
import com.rrajath.grove.org.orgLocale
import com.rrajath.grove.org.sameTitleAs
import com.rrajath.grove.ui.util.UiText
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.IsoFields
import java.util.Locale

/**
 * Inserts an expanded capture entry into a document at a [TargetLocation].
 * Pure text-splice operations: every line not touched by the insertion is
 * preserved byte-for-byte.
 */
object CaptureInserter {

    /**
     * [entryLines] is what was spliced in, captured at creation so [removeInsertion]
     * can check the lines are still there. It's a constructor property, not a
     * derived one, so a `copy(insertedAtLine = …)` (see `shiftForEdit`) keeps it.
     */
    data class Insertion(
        val newText: String,
        val insertedAtLine: Int,
        val entryLineCount: Int = 1,
        val entryLines: List<String> = newText.split("\n").let {
            it.subList(insertedAtLine.coerceIn(0, it.size), (insertedAtLine + entryLineCount).coerceIn(0, it.size))
        },
        /**
         * Date-tree headline lines this insertion created (outermost first), so
         * [removeInsertion] can take them out again when they're still empty.
         */
        val createdHeadings: List<String> = emptyList(),
        /** Empty lines added directly above the entry (a template's empty lines before). */
        val padBefore: Int = 0,
        /** Empty lines added directly below the entry (a template's empty lines after). */
        val padAfter: Int = 0,
        /**
         * The blank lines the padding replaced, so [removeInsertion] can put the
         * file's own spacing back.
         */
        val replacedLines: List<String> = emptyList(),
    )

    private val STARS = Regex("""^(\*+)\s+(.*)$""")
    private val HEADING_STARS = Regex("""^\*+(?=[ \t])""")
    private val DATE_TITLE = Regex("""^\d{4}(-W?\d{2}){0,2}([ \t].*)?$""")

    /**
     * [bodyOnly] (only meaningful for [TargetLocation.UnderHeading]; see
     * [isBodyOnly]) inserts [entry] verbatim into the target heading's own
     * body instead of re-leveling its first line into a child heading.
     *
     * [emptyLinesBefore] / [emptyLinesAfter] work like Emacs's
     * `:empty-lines-before` / `:empty-lines-after`: the run of blank lines on
     * that side of the entry becomes exactly that many. 0 leaves it alone.
     */
    fun insert(
        docText: String,
        location: TargetLocation,
        entry: String,
        today: LocalDate,
        keywords: OrgKeywords = OrgKeywords.DEFAULT,
        bodyOnly: Boolean = false,
        emptyLinesBefore: Int = 0,
        emptyLinesAfter: Int = 0,
    ): Insertion {
        fun splice(text: String, at: Int, lines: List<String>) =
            spliceSpaced(text, at, lines, emptyLinesBefore, emptyLinesAfter)
        return when (location) {
            is TargetLocation.TopOfFile -> {
                val doc = OrgParser.parse(docText, keywords)
                splice(docText, doc.preambleEnd, normalizeEntry(entry, 1))
            }

            is TargetLocation.BottomOfFile ->
                splice(docText, endOfFileLine(docText), normalizeEntry(entry, 1))

            is TargetLocation.UnderHeading -> {
                val doc = OrgParser.parse(docText, keywords)
                val target = findTarget(doc, location)
                    ?: throw CaptureTargetNotFound(
                        location.headingKey?.let { UiText.res(R.string.capture_target_no_id, it) }
                            ?: location.path.takeIf { it.isNotEmpty() }
                                ?.let { UiText.res(R.string.capture_target_no_path, it.joinToString(" / ")) }
                            ?: UiText.res(R.string.capture_target_no_title, location.title.orEmpty())
                    )
                if (bodyOnly) {
                    // Body text must sit above the target's first child heading,
                    // or it would belong to that child instead.
                    val line = if (location.appendLast) bodyEnd(doc, target) else target.bodyStart
                    splice(docText, line, entry.trimEnd('\n').split("\n"))
                } else {
                    val line = if (location.appendLast) subtreeEnd(doc, target) else firstChildLine(doc, target)
                    splice(docText, line, normalizeEntry(entry, target.level + 1))
                }
            }

            is TargetLocation.Datetree -> {
                val parent = if (location.hasHeading) {
                    findTarget(OrgParser.parse(docText, keywords), location)
                        ?: throw CaptureTargetNotFound(
                            location.id?.let { UiText.res(R.string.capture_target_no_id, it) }
                                ?: UiText.res(R.string.capture_target_no_path, location.path.joinToString(" / "))
                        )
                } else null
                insertDatetree(docText, entry, today, keywords, parent, location.treeType, ::splice)
            }
        }
    }

    /** The template's target heading is missing; [text] is the user-facing reason. */
    class CaptureTargetNotFound(val text: UiText) : Exception(text.toString())

    /**
     * Inserts [entry] as the last child of the heading at [headingPath] (exact
     * titles, outermost first, matched like the archive location's path). An
     * empty [headingPath] means the bottom of the file. Returns null when any
     * heading along the path is missing, so the caller can choose a fallback
     * instead of silently creating headings.
     */
    fun insertUnderPath(
        docText: String,
        headingPath: List<String>,
        entry: String,
        keywords: OrgKeywords = OrgKeywords.DEFAULT,
    ): Insertion? {
        if (headingPath.isEmpty()) return spliceEntry(docText, endOfFileLine(docText), normalizeEntry(entry, 1))
        val doc = OrgParser.parse(docText, keywords)
        val heading = findByPath(doc, headingPath) ?: return null
        return spliceEntry(docText, subtreeEnd(doc, heading), normalizeEntry(entry, heading.level + 1))
    }

    /**
     * The heading at [path] (exact titles, outermost first, each a direct
     * child of the one before), or null when any step is missing.
     */
    fun findByPath(doc: OrgDocument, path: List<String>): OrgHeadline? {
        if (path.isEmpty()) return null
        var target: OrgHeadline? = null
        for (title in path) {
            val siblings = target?.let { doc.directChildren(it) }
                ?: doc.headlines.filter { doc.parent(it) == null }
            val matches = sameTitleAs(title)
            target = siblings.firstOrNull { matches(it.title) } ?: return null
        }
        return target
    }

    /**
     * The heading an [TargetLocation.UnderHeading] capture lands under. One id
     * field matches either property, so legacy templates that saved a
     * CUSTOM_ID keep resolving after the switch to ID; the outline path, then
     * the exact title, are the fallbacks.
     */
    fun findTarget(doc: OrgDocument, location: TargetLocation.UnderHeading): OrgHeadline? =
        findHeading(doc, location.headingKey, location.path)
            ?: location.title?.let { doc.findByTitle(it) }

    /** The heading a [TargetLocation.Datetree] grows inside, or null for the top level / not found. */
    fun findTarget(doc: OrgDocument, location: TargetLocation.Datetree): OrgHeadline? =
        findHeading(doc, location.id, location.path)

    private fun findHeading(doc: OrgDocument, key: String?, path: List<String>): OrgHeadline? =
        key?.let { doc.findById(it) ?: doc.findByCustomId(it) } ?: findByPath(doc, path)

    /**
     * [target]'s outline path: the titles of its ancestors, outermost first,
     * ending with [target]'s own title. Drives the capture editor's target bar.
     */
    fun outlinePath(doc: OrgDocument, target: OrgHeadline): List<String> {
        val chain = ArrayDeque<OrgHeadline>()
        for (h in doc.headlines) {
            if (h.index > target.index) break
            while (chain.isNotEmpty() && chain.last().level >= h.level) chain.removeLast()
            chain.addLast(h)
        }
        return chain.map { it.title }
    }

    /**
     * True when an "under heading" capture adds content to the target
     * heading's body rather than a new child heading: the expanded template's
     * first non-blank line isn't a heading (e.g. a `- [ ] %?` checklist item
     * captured under "Shopping List"). Decided from the template once, when
     * the capture opens, not re-checked as the user types.
     */
    fun isBodyOnly(expandedText: String, location: TargetLocation): Boolean {
        if (location !is TargetLocation.UnderHeading) return false
        val first = expandedText.lineSequence().firstOrNull { it.isNotBlank() } ?: return true
        return STARS.matchEntire(first) == null
    }

    /**
     * Where appended body content goes: the end of [h]'s own body (before its
     * first child heading), above any trailing blank lines so a new list item
     * joins the list instead of sitting apart from it.
     */
    private fun bodyEnd(doc: OrgDocument, h: OrgHeadline): Int {
        var end = h.contentEnd
        while (end > h.bodyStart && doc.lines[end - 1].isBlank()) end--
        return end
    }

    /**
     * Appends [entry] verbatim at the bottom of [docText] with no re-leveling —
     * unlike [insert], which always turns the entry's first line into a
     * heading. Used for a Roam node's continuation body, which is plain
     * text/structure the template itself defines, not a new top-level entry.
     */
    fun appendVerbatim(docText: String, entry: String): Insertion =
        spliceEntry(docText, endOfFileLine(docText), entry.trimEnd('\n').split("\n"))

    /**
     * A Dailies capture into a day file that already exists: [entry] goes in
     * verbatim, like [appendVerbatim], at [location]'s end of the file.
     * [TargetLocation.TopOfFile] puts it before the first heading, as a plain
     * template's Top of file does; any other location puts it at the bottom.
     * [emptyLinesBefore] / [emptyLinesAfter] work as in [insert].
     *
     * The entry's leading blank lines are the template's gap below the file's
     * head. At the top they move below the entry, so it stays apart from the
     * day's earlier entries the same way a bottom insert does. A side with a
     * non-zero count drops the entry's own blank lines there, so the gap is
     * exactly that many. Bottom with 0 / 0 is byte-for-byte [appendVerbatim].
     */
    fun insertVerbatim(
        docText: String,
        location: TargetLocation,
        entry: String,
        emptyLinesBefore: Int = 0,
        emptyLinesAfter: Int = 0,
        keywords: OrgKeywords = OrgKeywords.DEFAULT,
    ): Insertion {
        var lines = entry.trimEnd('\n').split("\n")
        val top = location is TargetLocation.TopOfFile
        if (top) {
            val lead = lines.takeWhile { it.isBlank() }.size
            if (lead < lines.size) lines = lines.drop(lead) + List(lead) { "" }
        }
        if (emptyLinesBefore > 0) lines = lines.dropWhile { it.isBlank() }.ifEmpty { lines }
        val at = if (top) OrgParser.parse(docText, keywords).preambleEnd else endOfFileLine(docText)
        return spliceSpaced(docText, at, lines, emptyLinesBefore, emptyLinesAfter)
    }

    /**
     * [insertion] with the statistics cookies it changed recounted against
     * [before], the file it was made into. The remembered entry lines follow,
     * so [removeInsertion] still finds them.
     */
    fun recounted(before: OrgDocument, insertion: Insertion): Insertion {
        val text = CookieRecount.recount(before, insertion.newText)
        if (text == insertion.newText) return insertion
        val old = insertion.newText.split("\n")
        val new = text.split("\n")
        val from = insertion.insertedAtLine.coerceIn(0, new.size)
        return insertion.copy(
            newText = text,
            entryLines = new.subList(from, (from + insertion.entryLines.size).coerceAtMost(new.size)),
            createdHeadings = insertion.createdHeadings.map { line -> old.indexOf(line).let { if (it < 0) line else new[it] } },
        )
    }

    /**
     * Remove a previously spliced-in entry (e.g. an autosaved draft) so it can
     * be replaced by a fresh [insert] rather than duplicated.
     *
     * Another writer (a reminder action, a widget, sync) can shift the draft
     * between autosaves, so the lines are only removed where they still match
     * [Insertion.entryLines]: at the recorded line, else at the one other place
     * they occur. When they're gone or ambiguous, [text] comes back unchanged:
     * a leftover draft is recoverable, a deleted line of the user's isn't.
     */
    fun removeInsertion(text: String, insertion: Insertion): String {
        val entry = insertion.entryLines
        val lines = text.split("\n").toMutableList()
        val start = findLines(lines, entry, insertion.insertedAtLine) ?: return text
        val from = start - insertion.padBefore
        val to = start + entry.size + insertion.padAfter
        // The padding goes too, and the file's own blank lines come back, but
        // only while the pad lines are still blank: one typed into stays.
        val padIntact = from >= 0 && to <= lines.size &&
            (from until start).all { lines[it].isBlank() } &&
            (start + entry.size until to).all { lines[it].isBlank() }
        if (padIntact) {
            repeat(to - from) { lines.removeAt(from) }
            lines.addAll(from, insertion.replacedLines)
        } else {
            repeat(entry.size) { lines.removeAt(start) }
        }
        removeEmptyCreatedHeadings(lines, insertion.createdHeadings)
        return lines.joinToString("\n")
    }

    /**
     * Take out the date-tree headings an insertion created, innermost first,
     * each only while it is the one line with its text and has nothing under
     * it: a heading another capture has since filled stays, as do its parents.
     */
    private fun removeEmptyCreatedHeadings(lines: MutableList<String>, created: List<String>) {
        for (heading in created.asReversed()) {
            val at = lines.indices.singleOrNull { lines[it] == heading } ?: return
            val level = HEADING_STARS.find(heading)?.value?.length ?: return
            val next = lines.getOrNull(at + 1)
            val empty = next == null ||
                (next.isEmpty() && at + 1 == lines.lastIndex) ||
                (HEADING_STARS.find(next)?.value?.length ?: Int.MAX_VALUE) <= level
            if (!empty) return
            lines.removeAt(at)
        }
    }

    /**
     * Returns true if [text] has no meaningful heading title, i.e. the first
     * headline is missing or its title (after stripping any keyword/priority) is
     * blank. Used by the capture editor's save-guard to block empty headings.
     */
    fun hasBlankHeading(text: String, keywords: OrgKeywords = OrgKeywords.DEFAULT): Boolean {
        val doc = OrgParser.parse(text, keywords)
        return doc.headlines.firstOrNull()?.title.isNullOrBlank()
    }

    /** Heading depth an entry gets when inserted at [location], if statically known. */
    fun entryLevel(location: TargetLocation): Int? = when (location) {
        is TargetLocation.TopOfFile, is TargetLocation.BottomOfFile -> 1
        // Depends on the target heading's depth in the file; not known here.
        is TargetLocation.UnderHeading -> null
        // Inside a heading, the tree's depth depends on that heading's level.
        is TargetLocation.Datetree -> if (location.hasHeading) null else datetreeDepth(location.treeType) + 1
    }

    /** Number of date levels a [type] tree has: year, month/week, day. */
    fun datetreeDepth(type: DatetreeType): Int = if (type == DatetreeType.MONTH) 2 else 3

    /**
     * Make the capture editor WYSIWYG when the entry's depth is statically
     * known: see [relevelDraft]. Under a heading the depth depends on the
     * file, so the editor calls [relevelDraft] itself once it has loaded.
     */
    fun withHeadingStars(expanded: ExpandedTemplate, location: TargetLocation): ExpandedTemplate {
        val level = entryLevel(location) ?: return expanded
        return relevelDraft(expanded, level)
    }

    /**
     * Show a capture draft at the depth it will be saved at, so the stars the
     * user sees (and types relative to) are the stars that land in the file.
     * A draft starting with a heading has every heading shifted by the same
     * amount, exactly as [insert] will shift them; one without gets [level]
     * stars prefixed so the user types the heading right after them. The
     * cursor keeps its place in the text.
     */
    fun relevelDraft(expanded: ExpandedTemplate, level: Int): ExpandedTemplate {
        val text = expanded.text
        val lines = text.split("\n")
        val firstIdx = lines.indexOfFirst { it.isNotBlank() }
        val firstStars = lines.getOrNull(firstIdx)?.let { HEADING_STARS.find(it)?.value?.length }
        if (firstStars == null) {
            val stars = "*".repeat(level) + " "
            return ExpandedTemplate(stars + text, expanded.cursorOffset + stars.length)
        }
        val shift = level - firstStars
        if (shift == 0) return expanded
        val cursor = expanded.cursorOffset
        val out = StringBuilder()
        var newCursor = cursor
        var oldStart = 0
        lines.forEachIndexed { i, line ->
            val newLine = if (i < firstIdx) line else shiftHeading(line, shift, level)
            val newStart = out.length
            if (cursor >= oldStart && cursor <= oldStart + line.length) {
                // The stars change length at the start of the line only, so a
                // cursor past them moves by the difference; one inside them
                // stays inside the new run.
                val oldStars = HEADING_STARS.find(line)?.value?.length ?: 0
                val delta = newLine.length - line.length
                val inLine = cursor - oldStart
                newCursor = newStart + if (inLine >= oldStars) inLine + delta else minOf(inLine, oldStars + delta)
            }
            out.append(newLine)
            if (i < lines.lastIndex) out.append('\n')
            oldStart += line.length + 1
        }
        return ExpandedTemplate(out.toString(), newCursor)
    }

    // --- datetree ---

    fun yearTitle(d: LocalDate) = d.year.toString()
    fun monthTitle(d: LocalDate): String =
        "%04d-%02d %s".format(Locale.ROOT, d.year, d.monthValue, d.month.getDisplayName(TextStyle.FULL, orgLocale()))
    fun dayTitle(d: LocalDate): String =
        "%04d-%02d-%02d %s".format(
            Locale.ROOT,
            d.year, d.monthValue, d.dayOfMonth,
            d.dayOfWeek.getDisplayName(TextStyle.FULL, orgLocale()),
        )

    /** ISO week node title, e.g. `2026-W41` (org's week tree). */
    fun weekTitle(d: LocalDate): String =
        "%04d-W%02d".format(Locale.ROOT, d.get(IsoFields.WEEK_BASED_YEAR), d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))

    /**
     * The node titles of [today]'s branch of a [type] date tree, outermost
     * first. A week tree's year is the ISO week-based year, as in org, so the
     * first days of January can still sit under the previous year's last week.
     */
    fun datetreeTitles(today: LocalDate, type: DatetreeType): List<String> = when (type) {
        DatetreeType.DAY -> listOf(yearTitle(today), monthTitle(today), dayTitle(today))
        DatetreeType.WEEK ->
            listOf(today.get(IsoFields.WEEK_BASED_YEAR).toString(), weekTitle(today), dayTitle(today))
        DatetreeType.MONTH -> listOf(yearTitle(today), monthTitle(today))
    }

    /**
     * Finds or creates [today]'s branch of a [type] date tree, at the top level
     * or inside [parent], then appends [entry] as the last child of its last node.
     */
    private fun insertDatetree(
        docText: String,
        entry: String,
        today: LocalDate,
        keywords: OrgKeywords,
        parent: OrgHeadline?,
        type: DatetreeType,
        splice: (String, Int, List<String>) -> Insertion,
    ): Insertion {
        var text = docText
        // Parsed once, and again only after a level adds a node: a date tree
        // file is a journal that grows forever, and most captures land in a
        // year and month (often a day) that already exist.
        var doc = OrgParser.parse(text, keywords)
        // Nodes are only ever spliced in below [parent], so its line index holds.
        var parentLine = parent?.lineIndex
        var level = parent?.level ?: 0
        val created = mutableListOf<String>()
        for (title in datetreeTitles(today, type)) {
            level++
            // A node's numeric prefix is its title up to the first space ("2026-10").
            val node = ensureDateChild(text, doc, parentLine, level, title, prefix = title.substringBefore(' '))
            if (node.first !== text) {
                text = node.first
                doc = OrgParser.parse(text, keywords)
                created += doc.lines[node.second]
            }
            parentLine = node.second
        }
        val leaf = doc.headlines.first { it.lineIndex == parentLine }
        return splice(text, subtreeEnd(doc, leaf), normalizeEntry(entry, level + 1))
            .copy(createdHeadings = created)
    }

    /**
     * Find or create a date-tree node. [doc] is [text] parsed; [parent] is the
     * line index of the parent headline (null = top level). Returns (newText,
     * headlineLineIndex); newText is [text] itself when the node already exists.
     */
    private fun ensureDateChild(
        text: String,
        doc: OrgDocument,
        parent: Int?,
        level: Int,
        title: String,
        prefix: String,
    ): Pair<String, Int> {
        val siblings: List<OrgHeadline> = if (parent == null) {
            doc.headlines.filter { it.level == 1 }
        } else {
            val p = doc.headlines.first { it.lineIndex == parent }
            doc.directChildren(p)
        }

        // Matched and ordered on the numeric part only, like org-datetree, so a
        // node whose name is in another language ("2026-10 Oktober") is reused.
        val dateSiblings = siblings.filter { looksLikeDate(it.title) }
        dateSiblings.firstOrNull { datePart(it.title) == prefix }?.let { return text to it.lineIndex }

        // Chronological position among date-shaped siblings; others left in place.
        val insertBefore = dateSiblings.firstOrNull { datePart(it.title) > prefix }
        val insertLine = when {
            insertBefore != null -> insertBefore.lineIndex
            dateSiblings.isNotEmpty() -> subtreeEnd(doc, dateSiblings.last())
            parent != null -> subtreeEnd(doc, doc.headlines.first { it.lineIndex == parent })
            else -> endOfFileLine(text)
        }
        val headlineLine = "*".repeat(level) + " " + title
        val spliced = spliceEntry(text, insertLine, listOf(headlineLine))
        return spliced.newText to spliced.insertedAtLine
    }

    /** A date-tree title's numeric part: `2026-10` of `2026-10 October`. */
    private fun datePart(title: String): String = title.substringBefore(' ').substringBefore('\t')

    private fun looksLikeDate(title: String): Boolean = DATE_TITLE.matches(title)

    // --- splicing helpers ---

    /** First line after [h]'s own content, before its first child headline. */
    private fun firstChildLine(doc: OrgDocument, h: OrgHeadline): Int = h.contentEnd

    /** Line index just past [h]'s entire subtree. */
    private fun subtreeEnd(doc: OrgDocument, h: OrgHeadline): Int {
        val last = doc.subtree(h).lastOrNull() ?: h
        return last.contentEnd
    }

    /** Line index where bottom-of-file content goes (before a trailing-newline sentinel). */
    private fun endOfFileLine(text: String): Int {
        if (text.isEmpty()) return 0
        val lines = text.split("\n")
        return if (lines.last().isEmpty()) lines.size - 1 else lines.size
    }

    /**
     * Re-level the entry as a subtree, like org-capture: its first line
     * becomes a headline at [level] and every heading below it shifts by the
     * same amount, so a sub-heading the user typed one level deeper than the
     * entry stays its child. A first line without stars becomes the heading
     * text (and counts as level 1). Non-heading body lines are kept verbatim.
     */
    private fun normalizeEntry(entry: String, level: Int): List<String> {
        val lines = entry.trimEnd('\n').split("\n")
        val first = lines.first()
        val m = STARS.matchEntire(first)
        val headingText = (m?.groupValues?.get(2) ?: first).trim()
        val heading = "*".repeat(level) + " " + headingText
        val shift = level - (m?.groupValues?.get(1)?.length ?: 1)
        return listOf(heading) + lines.drop(1).map { shiftHeading(it, shift, level) }
    }

    /**
     * [line] with its heading stars (if it is a heading) shifted by [shift],
     * never shallower than [minLevel]: a heading typed above the entry's own
     * level would otherwise escape the target heading, so it becomes the
     * entry's sibling instead.
     */
    private fun shiftHeading(line: String, shift: Int, minLevel: Int): String {
        val stars = HEADING_STARS.find(line)?.value ?: return line
        val level = (stars.length + shift).coerceAtLeast(minLevel)
        return "*".repeat(level) + line.substring(stars.length)
    }

    /**
     * [spliceEntry] with a template's empty lines around the entry: the blank
     * run above [atLine] becomes [before] empty lines (none at the start of the
     * file, as in Emacs) and the one below becomes [after]. A side set to 0 is
     * left untouched; with both 0 this is [spliceEntry].
     */
    private fun spliceSpaced(text: String, atLine: Int, entryLines: List<String>, before: Int, after: Int): Insertion {
        if (before <= 0 && after <= 0) return spliceEntry(text, atLine, entryLines)
        val lines = if (text.isEmpty()) mutableListOf() else text.split("\n").toMutableList()
        // A trailing empty element is the final newline, never a blank line.
        val terminated = text.isEmpty() || lines.last().isEmpty()
        if (text.isNotEmpty() && terminated) lines.removeAt(lines.lastIndex)
        val at = atLine.coerceIn(0, lines.size)
        var start = at
        if (before > 0) while (start > 0 && lines[start - 1].isBlank()) start--
        var end = at
        if (after > 0) while (end < lines.size && lines[end].isBlank()) end++
        val entry = if (after > 0) entryLines.dropLastWhile { it.isBlank() }.ifEmpty { entryLines } else entryLines
        val padBefore = if (before > 0 && start > 0) before else 0
        val padAfter = maxOf(after, 0)
        val replaced = lines.subList(start, end).toList()
        repeat(end - start) { lines.removeAt(start) }
        lines.addAll(start, List(padBefore) { "" } + entry + List(padAfter) { "" })
        // Trailing empty lines need a final newline after them to be lines at all.
        val endsFile = start + padBefore + entry.size + padAfter == lines.size
        val newText = lines.joinToString("\n") + if (terminated || (endsFile && padAfter > 0)) "\n" else ""
        return Insertion(
            newText, start + padBefore, entry.size,
            padBefore = padBefore, padAfter = padAfter, replacedLines = replaced,
        )
    }

    private fun spliceEntry(text: String, atLine: Int, entryLines: List<String>): Insertion {
        if (text.isEmpty()) {
            return Insertion(entryLines.joinToString("\n") + "\n", 0, entryLines.size)
        }
        val lines = text.split("\n").toMutableList()
        var at = atLine.coerceIn(0, lines.size)
        // A trailing empty element is the file's final newline: insert before
        // it so the entry stays newline-terminated instead of creating a blank
        // line plus an unterminated last line.
        if (at == lines.size && lines.last().isEmpty()) at--
        lines.addAll(at, entryLines)
        return Insertion(lines.joinToString("\n"), at, entryLines.size)
    }
}
