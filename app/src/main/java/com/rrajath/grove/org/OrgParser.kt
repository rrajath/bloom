// i18n: org syntax, never translate
package com.rrajath.grove.org

/**
 * Sentinel line index for the "intro": a file's real content before its first
 * `*` heading (org's zeroth section), surfaced as its own note (outline row,
 * read view, search row). Distinct from the preface, which is the file's `#+KEY:`
 * lines. The intro has no headline line, so `-1` stands in wherever a note is addressed
 * by (fileName, lineIndex) — the index rows, [com.rrajath.grove.ui.vault.NoteRef],
 * and search results.
 */
const val INTRO_LINE_INDEX = -1

/**
 * A line that is nothing but active `<…>` timestamps (and whitespace): the
 * dedicated bare-timestamp line [OrgMutations.setActiveTimestamps] manages.
 * Shared with [OrgMutations], which writes/detects that line.
 */
internal val PURE_ACTIVE_TS_LINE = Regex("""^\s*(?:<[^<>\n]+>(?:--<[^<>\n]+>)?\s*)+$""")

/**
 * Parse a line that holds only active `<…>` timestamps (and whitespace).
 * Returns the parsed active timestamps, or an empty list when the line
 * contains anything else or no valid active timestamps.
 */
internal fun parsePureActiveTimestampLine(line: String): List<OrgTimestamp> {
    if (!PURE_ACTIVE_TS_LINE.matches(line)) return emptyList()
    val stamps = OrgTimestamp.parseAll(line.trim())
    return if (stamps.isNotEmpty() && stamps.all { it.active }) stamps else emptyList()
}

/** SCHEDULED / DEADLINE / CLOSED metadata from a headline's planning line. */
data class Planning(
    val scheduled: OrgTimestamp? = null,
    val deadline: OrgTimestamp? = null,
    val closed: OrgTimestamp? = null,
) {
    val isEmpty: Boolean get() = scheduled == null && deadline == null && closed == null
}

/**
 * One headline in the document, indexing into the document's line list.
 * The document text is the source of truth; this is a parsed view over it.
 */
data class OrgHeadline(
    /** Position in document order (0-based). */
    val index: Int,
    /** Line index of the `*` headline line. */
    val lineIndex: Int,
    val level: Int,
    val keyword: String?,
    val priority: Char?,
    val title: String,
    /** The headline's own tags (not inherited). */
    val tags: List<String>,
    val planning: Planning,
    val properties: Map<String, String>,
    /** Raw lines inside a `:LOGBOOK: ... :END:` drawer, marker lines excluded. */
    val logbook: List<String> = emptyList(),
    /**
     * Bare active timestamps in the headline's *own* body (`<2026-09-08 Mon>`,
     * or a range `<a>--<b>`), descendants and drawers excluded. These are events
     * on their date, never overdue. The planning line's SCHEDULED/DEADLINE
     * stamps are parsed separately into [planning] and never appear here.
     */
    val activeTimestamps: List<OrgTimestamp> = emptyList(),
    /**
     * The active timestamps on the headline's dedicated timestamp line(s) — one
     * or more consecutive lines that are nothing but `<…>` stamps (and
     * whitespace), living right after the planning line and before any drawers,
     * or directly below the drawers at the start of the body (where Bloom puts
     * them when the heading has a `:PROPERTIES:` drawer, see
     * [OrgMutations.setActiveTimestamps]). This is the subset the tabbed Dates
     * editor manages; [activeTimestamps] additionally includes any stamp the
     * note carries inline in its prose, which the editor leaves alone. Empty
     * when neither position holds one.
     */
    val dedicatedActiveTimestamps: List<OrgTimestamp> = emptyList(),
    /**
     * Number of consecutive leading pure active-timestamp lines at [bodyStart]
     * that were folded into [dedicatedActiveTimestamps] (0 when the dedicated
     * lines sit above the drawers or there are none).
     */
    val bodyDedicatedLineCount: Int = 0,
    /**
     * First line of body content: after the planning line, the dedicated
     * active-timestamp line (only when it's in its canonical position above
     * the drawers), and any properties/logbook drawers.
     */
    val bodyStart: Int,
    /** Exclusive end: line index of the next headline (any level) or EOF. */
    val contentEnd: Int,
) {
    val id: String? get() = properties["ID"]
    val customId: String? get() = properties["CUSTOM_ID"]
}

/**
 * A parsed org file. [text] is verbatim file content: serialization returns
 * it unchanged, so parse → serialize is byte-identical by construction.
 */
class OrgDocument(
    val text: String,
    val keywords: OrgKeywords,
    val lines: List<String>,
    val fileTags: List<String>,
    val headlines: List<OrgHeadline>,
) {
    /** Line index where the first headline starts; preamble is lines before it. */
    val preambleEnd: Int = headlines.firstOrNull()?.lineIndex ?: lines.size

    /**
     * File-level `#+KEY: value` lines: the leading keyword run before the
     * intro (up to [introStart]), in file order. Keyword-looking lines inside
     * the intro (e.g. `#+attr_org:` above an image) belong to that content,
     * not the preface. Key is rendered exactly as written, e.g. "#+TITLE:":
     * casing/format preserved.
     */
    val preambleKeywords: List<Pair<String, String>> by lazy {
        lines.subList(0, introStart).mapNotNull { line ->
            OrgParser.PREAMBLE_KEYWORD.matchEntire(line.trim())?.let { m ->
                "#+${m.groupValues[1]}:" to m.groupValues[2].trim()
            }
        }
    }

    /**
     * File-level `#+TITLE:` value from the preamble (before the first headline),
     * or null when the file has no `#+TITLE:` line. Checks [preambleKeywords]
     * first and falls back to scanning the rest of the preamble (outside
     * `#+BEGIN_…`/`#+END_…` blocks) so `#+TITLE:` is still found if non-keyword
     * lines precede it.
     */
    val fileTitle: String? by lazy {
        preambleKeywords.firstOrNull { it.first.equals("#+TITLE:", ignoreCase = true) }?.second
            ?: run {
                var inBlock: String? = null
                for (i in introStart until preambleEnd) {
                    val trimmed = lines[i].trim()
                    if (inBlock != null) {
                        val endMatch = BlockScan.END.matchEntire(trimmed)
                        if (endMatch != null && endMatch.groupValues[1].equals(inBlock, ignoreCase = true)) {
                            inBlock = null
                        }
                        continue
                    }
                    val beginMatch = BlockScan.BEGIN.matchEntire(trimmed)
                    if (beginMatch != null) {
                        inBlock = beginMatch.groupValues[1]
                        continue
                    }
                    val kw = OrgParser.PREAMBLE_KEYWORD.matchEntire(trimmed) ?: continue
                    if (kw.groupValues[1].equals("TITLE", ignoreCase = true)) {
                        return@run kw.groupValues[2].trim()
                    }
                }
                null
            }
    }

    /**
     * Line index of the first line that isn't a `# ` comment line (such as an
     * Emacs `# -*- ... -*-` file-local variable header): where the file-level
     * property drawer must start, and where a new one is inserted. Mirrors
     * org-mode's `org-get-property-block` / `org-insert-property-drawer`, which
     * skip leading comment lines only, not blank lines.
     */
    internal val fileDrawerSlot: Int by lazy {
        var i = 0
        while (i < preambleEnd && OrgParser.isCommentLine(lines[i])) i++
        i
    }

    /**
     * Inclusive line range (drawer markers included) of the leading file-level
     * `:PROPERTIES: … :END:` drawer, or null when there is no such closed drawer
     * at the top of the file. The drawer must open on [fileDrawerSlot]: the first
     * line, or right after leading comment lines. A blank line before it means
     * it isn't the file drawer, as in org-mode.
     */
    internal val fileDrawerLineRange: IntRange? by lazy {
        val i = fileDrawerSlot
        if (i >= preambleEnd || !lines[i].trim().equals(":PROPERTIES:", ignoreCase = true)) {
            null
        } else {
            val end = (i + 1 until preambleEnd).firstOrNull {
                lines[it].trim().equals(":END:", ignoreCase = true)
            }
            if (end == null) null else i..end
        }
    }

    /**
     * A leading file-level `:PROPERTIES: … :END:` drawer (before the first
     * headline and before any `#+KEY:` lines, optionally preceded by `# `
     * comment lines), as ordered `:KEY:` → value pairs in file order.
     * Empty when the preamble has no such drawer, or when the drawer is
     * unclosed (degrades exactly like [introStart], which treats an unclosed
     * drawer as prose).
     */
    val filePropertyDrawer: List<Pair<String, String>> by lazy {
        val range = fileDrawerLineRange ?: return@lazy emptyList()
        (range.first + 1 until range.last).mapNotNull { i ->
            OrgParser.PROPERTY_LINE.matchEntire(lines[i])?.let { m ->
                ":${m.groupValues[1]}:" to m.groupValues[2].trim()
            }
        }
    }

    /**
     * The file-level `:ID:` from the leading [filePropertyDrawer], if any. This is
     * an org-id target for the whole file: a `[[id:…]]` link matching it resolves
     * to the file's outline.
     */
    val fileId: String? by lazy {
        filePropertyDrawer.firstOrNull { it.first.equals(":ID:", ignoreCase = true) }?.second
    }

    /**
     * First line index of the intro: the real content in the preamble (the region
     * before the first headline). Skips a leading file-level `:PROPERTIES: … :END:`
     * drawer, `#+KEY:` lines, `# ` comment lines (including Emacs `-*-` headers),
     * and blank lines. Equals [preambleEnd] when the preamble has no real prose.
     */
    val introStart: Int by lazy {
        var i = fileDrawerLineRange?.let { it.last + 1 } ?: 0
        while (i < preambleEnd) {
            val line = lines[i]
            val isKeyword = OrgParser.PREAMBLE_KEYWORD.matchEntire(line.trim()) != null
            if (line.isNotBlank() && !isKeyword && !OrgParser.isCommentLine(line)) break
            i++
        }
        i
    }

    /** The intro: preamble lines from [introStart] up to the first headline. */
    val introBody: List<String> get() = lines.subList(introStart, preambleEnd)

    /** Whether the file has an intro: real (non-keyword, non-drawer) content before its first headline. */
    val hasIntro: Boolean get() = introBody.any { it.isNotBlank() }

    /** One-line label for the intro note: its first non-blank content line, trimmed. */
    val introTitle: String get() = introBody.firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    /**
     * Each headline's own `CLOCK:` lines (indexed by [OrgHeadline.index]),
     * scanned once on first use rather than during [OrgParser.parse], so the
     * re-parse after every mutation pays nothing for clocks it never reads.
     */
    internal val clockIndex: List<List<OrgClock>> by lazy { OrgClock.scan(this) }

    /** Backing field of [clockSummary], filled on first use like [clockIndex]. */
    internal val clockSummaryCache: ClockSummary by lazy { OrgClock.summarize(this) }

    fun serialize(): String = text

    /**
     * Whether [h] has any nested headline, i.e. anything folding would hide.
     * O(1): the next headline in document order is deeper iff a subtree exists.
     * Use this for foldability checks instead of `directChildren(h).isNotEmpty()`,
     * which is O(subtree) and becomes O(n²) when run across every headline.
     */
    fun hasDescendants(h: OrgHeadline): Boolean =
        (headlines.getOrNull(h.index + 1)?.level ?: 0) > h.level

    fun directChildren(h: OrgHeadline): List<OrgHeadline> {
        val children = mutableListOf<OrgHeadline>()
        for (i in (h.index + 1) until headlines.size) {
            val other = headlines[i]
            if (other.level <= h.level) break
            if (other.level == h.level + 1) children.add(other)
        }
        return children
    }

    /** All descendants of [h] (its subtree, excluding itself). */
    fun subtree(h: OrgHeadline): List<OrgHeadline> {
        val result = mutableListOf<OrgHeadline>()
        for (i in (h.index + 1) until headlines.size) {
            val other = headlines[i]
            if (other.level <= h.level) break
            result.add(other)
        }
        return result
    }

    fun parent(h: OrgHeadline): OrgHeadline? {
        for (i in (h.index - 1) downTo 0) {
            if (headlines[i].level < h.level) return headlines[i]
        }
        return null
    }

    /** Own tags + ancestor tags + file tags, deduplicated, own-first. */
    fun inheritedTags(h: OrgHeadline): List<String> {
        val result = LinkedHashSet(h.tags)
        var p = parent(h)
        while (p != null) {
            result.addAll(p.tags)
            p = parent(p)
        }
        result.addAll(fileTags)
        return result.toList()
    }

    /**
     * [inheritedTags] for every headline (indexed by [OrgHeadline.index]) in a
     * single forward pass with an ancestor stack. Indexing a whole file via
     * repeated [inheritedTags]/[parent] calls is O(n²); this is O(n·depth).
     */
    fun inheritedTagsAll(): List<List<String>> {
        val result = ArrayList<List<String>>(headlines.size)
        // (level, own tags + ancestor tags nearest-first) along the current path.
        val stack = ArrayDeque<Pair<Int, List<String>>>()
        for (h in headlines) {
            while (stack.isNotEmpty() && stack.last().first >= h.level) stack.removeLast()
            val parentChain = stack.lastOrNull()?.second ?: emptyList()
            val dedup = LinkedHashSet(h.tags)
            dedup.addAll(parentChain)
            dedup.addAll(fileTags)
            result.add(dedup.toList())
            stack.addLast(h.level to h.tags + parentChain)
        }
        return result
    }

    /** Body lines belonging to the headline itself (planning/properties excluded). */
    fun bodyOf(h: OrgHeadline): List<String> {
        val end = minOf(h.contentEnd, headlines.getOrNull(h.index + 1)?.lineIndex ?: lines.size)
        if (h.bodyStart >= end) return emptyList()
        return lines.subList(h.bodyStart, end)
    }

    /**
     * [bodyOf] without any leading bare active-timestamp lines when [h] carries
     * them below its drawers (at the start of its body — see
     * [OrgMutations.setActiveTimestamps]). Dedicated timestamp lines above the
     * drawers already sit outside [bodyOf], so there is nothing to strip there.
     * Read mode and the Outline preview show [OrgHeadline.dedicatedActiveTimestamps]
     * as chips, so those lines would otherwise appear twice: once as chips, once
     * as plain body text. Inline `<…>` stamps inside prose are left alone.
     */
    fun bodyWithoutDedicatedTimestamp(h: OrgHeadline): List<String> =
        bodyOf(h).drop(h.bodyDedicatedLineCount)

    /** [OrgHeadline.bodyStart] shifted past the lines [bodyWithoutDedicatedTimestamp] drops, so
     *  body-relative block line numbers still resolve to absolute document lines. */
    fun bodyStartWithoutDedicatedTimestamp(h: OrgHeadline): Int =
        h.bodyStart + h.bodyDedicatedLineCount

    /** Exclusive end line of [h]'s entire subtree (own content + descendants). */
    fun subtreeEndLine(h: OrgHeadline): Int =
        (subtree(h).lastOrNull() ?: h).contentEnd

    fun findById(id: String): OrgHeadline? = headlines.firstOrNull { it.id == id }
    fun findByCustomId(customId: String): OrgHeadline? =
        headlines.firstOrNull { it.customId == customId }
    fun findByTitle(title: String): OrgHeadline? {
        val matches = sameTitleAs(title)
        return headlines.firstOrNull { matches(it.title) }
    }
}

object OrgParser {

    private val HEADLINE = Regex("""^(\*+)\s+(.*)$""")
    // Org's [[:alnum:]_@#%] in any script (\p{M} keeps combining marks like Arabic
    // harakat inside the word). Keep in sync with OrgSyntaxHighlight.TAGS_AT_END.
    private val TAGS_AT_END = Regex("""\s+(:[\p{L}\p{M}\p{N}_@#%-]+(?::[\p{L}\p{M}\p{N}_@#%-]+)*:)\s*$""")
    private val PRIORITY = Regex("""^\[#([A-Za-z])\]\s*""")
    private val FILETAGS = Regex("""^#\+(?i:FILETAGS):\s*(.*)$""")
    internal val PROPERTY_LINE = Regex("""^\s*:([^:\s]+):\s*(.*)$""")
    private val PLANNING_PART = Regex("""(SCHEDULED|DEADLINE|CLOSED):\s*""")

    internal val PREAMBLE_KEYWORD = Regex("""^#\+([A-Za-z][A-Za-z0-9_-]*):(.*)$""")

    /**
     * Org-mode comment line: optional leading whitespace, `#`, then whitespace
     * or end-of-line (e.g. `# -*- mode: org; -*-`, `# note`, or bare `#`).
     * Distinct from `#+KEY:` keyword lines, where `#` is followed by `+`.
     */
    internal fun isCommentLine(line: String): Boolean {
        val t = line.trimStart()
        return t == "#" || (t.length >= 2 && t[0] == '#' && t[1].isWhitespace())
    }

    fun parse(text: String, keywords: OrgKeywords = OrgKeywords.DEFAULT): OrgDocument {
        val lines = text.split("\n")
        val fileTags = mutableListOf<String>()
        data class Raw(val lineIndex: Int, val level: Int, val rest: String)

        val rawHeadlines = mutableListOf<Raw>()
        lines.forEachIndexed { i, line ->
            val m = if (line.isNotEmpty() && line[0] == '*') HEADLINE.matchEntire(line) else null
            if (m != null) {
                rawHeadlines.add(Raw(i, m.groupValues[1].length, m.groupValues[2]))
            } else if (rawHeadlines.isEmpty()) {
                FILETAGS.matchEntire(line.trim())?.let { ft ->
                    fileTags.addAll(parseTagList(ft.groupValues[1]))
                }
            }
        }

        val headlines = rawHeadlines.mapIndexed { idx, raw ->
            val contentEnd = rawHeadlines.getOrNull(idx + 1)?.lineIndex ?: lines.size
            parseHeadline(idx, raw.lineIndex, raw.level, raw.rest, lines, contentEnd, keywords)
        }

        return OrgDocument(text, keywords, lines, fileTags, headlines)
    }

    private fun parseTagList(value: String): List<String> =
        value.split(':', ' ').map { it.trim() }.filter { it.isNotEmpty() }

    private fun parseHeadline(
        index: Int,
        lineIndex: Int,
        level: Int,
        restIn: String,
        lines: List<String>,
        contentEnd: Int,
        keywords: OrgKeywords,
    ): OrgHeadline {
        var rest = restIn

        // Trailing tags
        var tags = emptyList<String>()
        TAGS_AT_END.find(rest)?.let { m ->
            tags = m.groupValues[1].trim(':').split(':').filter { it.isNotEmpty() }
            rest = rest.removeRange(m.range)
        }

        // TODO keyword (must be a configured keyword followed by space/EOL)
        var keyword: String? = null
        val firstWord = rest.substringBefore(' ')
        if (firstWord in keywords.all && (rest.length == firstWord.length || rest[firstWord.length] == ' ')) {
            keyword = firstWord
            rest = rest.drop(firstWord.length).trimStart()
        }

        // Priority cookie
        var priority: Char? = null
        PRIORITY.find(rest)?.let { m ->
            priority = m.groupValues[1][0]
            rest = rest.removeRange(m.range)
        }

        val title = rest.trim()

        // Planning line (single line immediately after the headline)
        var cursor = lineIndex + 1
        var planning = Planning()
        if (cursor < contentEnd && isPlanningLine(lines[cursor])) {
            planning = parsePlanning(lines[cursor])
            cursor++
        }

        // Dedicated active-timestamp line(s) right after the planning line, before
        // any drawers: where Bloom writes them when the heading has no
        // :PROPERTIES: drawer. With one, Bloom writes them below the drawer run
        // instead (Org hides a property drawer that doesn't directly follow
        // the planning line); that layout is picked up further down, once the
        // drawer run has been scanned. Both positions are read, including
        // multiple consecutive bare timestamp lines stacked one per line.
        val aboveDrawerTimestamps = mutableListOf<OrgTimestamp>()
        while (cursor < contentEnd) {
            val stamps = parsePureActiveTimestampLine(lines[cursor])
            if (stamps.isEmpty()) break
            aboveDrawerTimestamps.addAll(stamps)
            cursor++
        }

        // Drawers (:PROPERTIES: and/or :LOGBOOK:), immediately after the planning
        // line/dedicated timestamp, in either order: org-mode allows both
        // orderings depending on whether log notes are configured to insert
        // above or below properties.
        val properties = linkedMapOf<String, String>()
        val logbook = mutableListOf<String>()
        var scanningDrawers = true
        while (scanningDrawers && cursor < contentEnd) {
            val marker = lines[cursor].trim()
            when {
                marker.equals(":PROPERTIES:", ignoreCase = true) -> {
                    val pending = linkedMapOf<String, String>()
                    var i = cursor + 1
                    var closed = false
                    while (i < contentEnd) {
                        val line = lines[i].trim()
                        if (line.equals(":END:", ignoreCase = true)) {
                            closed = true
                            break
                        }
                        PROPERTY_LINE.matchEntire(lines[i])?.let { m ->
                            pending[m.groupValues[1]] = m.groupValues[2].trim()
                        }
                        i++
                    }
                    // An unclosed drawer is body text, not properties.
                    if (closed) {
                        properties.putAll(pending)
                        cursor = i + 1
                    } else {
                        scanningDrawers = false
                    }
                }
                marker.equals(":LOGBOOK:", ignoreCase = true) -> {
                    val pending = mutableListOf<String>()
                    var i = cursor + 1
                    var closed = false
                    while (i < contentEnd) {
                        val line = lines[i].trim()
                        if (line.equals(":END:", ignoreCase = true)) {
                            closed = true
                            break
                        }
                        pending.add(lines[i])
                        i++
                    }
                    // An unclosed drawer is body text, not a logbook.
                    if (closed) {
                        logbook.addAll(pending)
                        cursor = i + 1
                    } else {
                        scanningDrawers = false
                    }
                }
                else -> scanningDrawers = false
            }
        }

        val body = if (cursor < contentEnd) lines.subList(cursor, contentEnd) else emptyList()
        val bodyActiveTimestamps = OrgTimestamp.parseAll(body.joinToString("\n"))
            .filter { it.active }
        // Below-drawer layout: one or more consecutive pure active-timestamp
        // lines right after the drawers, at the start of [body].
        var bodyDedicatedLineCount = 0
        val bodyDedicated = mutableListOf<OrgTimestamp>()
        if (aboveDrawerTimestamps.isEmpty()) {
            for (line in body) {
                val stamps = parsePureActiveTimestampLine(line)
                if (stamps.isEmpty()) break
                bodyDedicated.addAll(stamps)
                bodyDedicatedLineCount++
            }
        }
        val dedicatedActiveTimestamps =
            if (aboveDrawerTimestamps.isNotEmpty()) aboveDrawerTimestamps else bodyDedicated
        // A stamp in the title (`* <2027-01-06 Wed 10:00> Appointment`) makes the
        // heading an event on that day too, as in Emacs (issue 157). It stays in
        // [title]: the heading line is rebuilt from it on every edit.
        // Without a `<` the title can't carry an active stamp: skip the scan.
        val titleActiveTimestamps =
            if ('<' in title) OrgTimestamp.parseAll(title).filter { it.active } else emptyList()
        // Above-drawer stamps sit before [body], so include them alongside
        // [bodyActiveTimestamps]; below-drawer dedicated lines are already
        // inside [body] (and thus in [bodyActiveTimestamps]).
        val activeTimestamps = titleActiveTimestamps + aboveDrawerTimestamps + bodyActiveTimestamps

        return OrgHeadline(
            index = index,
            lineIndex = lineIndex,
            level = level,
            keyword = keyword,
            priority = priority,
            title = title,
            tags = tags,
            planning = planning,
            properties = properties,
            logbook = logbook,
            activeTimestamps = activeTimestamps,
            dedicatedActiveTimestamps = dedicatedActiveTimestamps,
            bodyDedicatedLineCount = bodyDedicatedLineCount,
            bodyStart = cursor,
            contentEnd = contentEnd,
        )
    }

    private fun parsePlanning(line: String): Planning {
        var scheduled: OrgTimestamp? = null
        var deadline: OrgTimestamp? = null
        var closed: OrgTimestamp? = null
        val parts = PLANNING_PART.findAll(line).toList()
        parts.forEachIndexed { i, m ->
            val valueEnd = parts.getOrNull(i + 1)?.range?.first ?: line.length
            val value = line.substring(m.range.last + 1, valueEnd)
            val ts = OrgTimestamp.parse(value)
            when (m.groupValues[1]) {
                "SCHEDULED" -> scheduled = ts
                "DEADLINE" -> deadline = ts
                "CLOSED" -> closed = ts
            }
        }
        return Planning(scheduled, deadline, closed)
    }
}

/** Shared by [OrgParser] and [OrgMutations]. */
internal fun isPlanningLine(line: String): Boolean {
    val t = line.trimStart()
    return t.startsWith("SCHEDULED:") || t.startsWith("DEADLINE:") || t.startsWith("CLOSED:")
}
