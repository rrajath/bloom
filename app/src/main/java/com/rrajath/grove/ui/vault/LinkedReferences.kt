package com.rrajath.grove.ui.vault

import com.rrajath.grove.PerfTrace
import com.rrajath.grove.data.NoteEntity
import com.rrajath.grove.data.NoteOutlineRow
import com.rrajath.grove.org.OrgLinkParser
import com.rrajath.grove.org.OrgLinkTarget
import com.rrajath.grove.ui.components.orgInlineLinks
import com.rrajath.grove.ui.components.orgInlinePlainText

/** One `[[id:…]]` link elsewhere in the vault that resolves to the note the sheet was opened for. */
data class LinkedReferenceHit(
    val fileName: String,
    val lineIndex: Int,
    val orgId: String?,
    val customId: String?,
    /** Ancestor path down to and including the referencing note's own title; empty for a file intro. */
    val crumb: String,
    /** Raw org body of the referencing note, for rendering with `annotateOrgInline`. */
    val body: String,
    /** The raw `[[target]]` string that resolved here, so the UI can find + highlight its rendered range via `orgInlineLinks`. */
    val matchedTarget: String,
    /** Raw org title of the referencing note. */
    val title: String = "",
    /** The link sits in the heading title, not the body (org-roam counts both). */
    val inTitle: Boolean = false,
) {
    /** The raw org text the link sits in: the title or the body. */
    val snippet: String get() = if (inTitle) title else body
}

/** A plain-text mention of the note's title elsewhere, with no link syntax around it. */
data class UnlinkedMentionHit(
    val fileName: String,
    val lineIndex: Int,
    val orgId: String?,
    val customId: String?,
    val crumb: String,
    val body: String,
    /** Character range of the mention within `orgInlinePlainText(snippet)`. */
    val plainTextRange: IntRange,
    /** Raw org title of the mentioning note. */
    val title: String = "",
    /** The mention sits in the heading title, not the body. */
    val inTitle: Boolean = false,
) {
    /** The raw org text the mention sits in: the title or the body. */
    val snippet: String get() = if (inTitle) title else body
}

data class LinkedReferenceFileGroup(val fileName: String, val hits: List<LinkedReferenceHit>)

data class LinkedReferencesResult(
    val linkedByFile: List<LinkedReferenceFileGroup>,
    val unlinked: List<UnlinkedMentionHit>,
) {
    val linkedCount: Int get() = linkedByFile.sumOf { it.hits.size }
    val unlinkedCount: Int get() = unlinked.size

    companion object {
        val EMPTY = LinkedReferencesResult(emptyList(), emptyList())
    }
}

/**
 * Ancestor-path breadcrumb (own title included, file name excluded) for every
 * heading in [headings], keyed by (fileName, lineIndex). Same one-pass
 * ancestor-stack shape as `LinkPickerSearch.buildLinkSearchIndex`'s crumbs,
 * except the path here ends at the heading itself -- this labels "where a
 * reference sits", not "where to browse from" -- and the file name is left
 * off since callers already group references by file.
 */
fun buildOwnPathCrumbs(headings: List<NoteOutlineRow>): Map<Pair<String, Int>, String> {
    val out = HashMap<Pair<String, Int>, String>(headings.size * 2)
    var i = 0
    while (i < headings.size) {
        val file = headings[i].fileName
        val stack = ArrayDeque<Pair<Int, String>>()
        while (i < headings.size && headings[i].fileName == file) {
            val row = headings[i]
            while (stack.isNotEmpty() && stack.last().first >= row.level) stack.removeLast()
            // A title holding a link (`* See [[id:…][Kyoto]]`) shows as its text, not the raw link.
            val title = if ("[[" in row.title) orgInlinePlainText(row.title) else row.title
            out[file to row.lineIndex] = (stack.map { it.second } + title).joinToString(" › ")
            stack.addLast(row.level to title)
            i++
        }
    }
    return out
}

/** Every file that produced at least one hit in [result], sorted. */
fun hitFiles(result: LinkedReferencesResult): List<String> =
    (result.linkedByFile.map { it.fileName } + result.unlinked.map { it.fileName }).distinct().sorted()

/** [result] with each hit's crumb filled in from [crumbs] (see [buildOwnPathCrumbs]). */
fun withCrumbs(result: LinkedReferencesResult, crumbs: Map<Pair<String, Int>, String>): LinkedReferencesResult =
    LinkedReferencesResult(
        linkedByFile = result.linkedByFile.map { group ->
            group.copy(hits = group.hits.map { it.copy(crumb = crumbs[it.fileName to it.lineIndex].orEmpty()) })
        },
        unlinked = result.unlinked.map { it.copy(crumb = crumbs[it.fileName to it.lineIndex].orEmpty()) },
    )

/** Escapes `%`, `_`, and `\` in [s] so it can be passed as a literal LIKE needle with `ESCAPE '\\'`. */
fun escapeLikeNeedle(s: String): String =
    s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

/**
 * Every `[[id:targetId]]` link elsewhere in the vault that actually resolves
 * to this note (heading or whole file), grouped by source file, plus every
 * other note whose heading title or body plainly mentions [title] without
 * linking to it. Both halves look at the title as well as the body, as
 * org-roam does (it scans the whole file). [selfKey] excludes the note itself
 * from both. Pure over pre-fetched
 * data (see `IndexDao.notesWithTextContaining`) so it's JVM-testable without
 * a database.
 *
 * [linkCandidates] and [mentionCandidates] only need to contain the
 * substring -- this does the precise parse (via [OrgLinkParser]) that turns a
 * substring hit into a real backlink, filtering out coincidental matches
 * (e.g. an unrelated `id:` fragment that isn't actually inside `[[ ]]`).
 */
fun computeLinkedReferences(
    targetId: String?,
    title: String,
    selfKey: Pair<String, Int>,
    linkCandidates: List<NoteEntity>,
    mentionCandidates: List<NoteEntity>,
    crumbs: Map<Pair<String, Int>, String>,
): LinkedReferencesResult {
    val linked = mutableListOf<LinkedReferenceHit>()
    val linkedKeys = HashSet<Pair<String, Int>>()
    // Each step always emits its section, even with nothing to do, so the
    // benchmark sees every step on every load.
    PerfTrace.section(PerfTrace.ROAM_BACKLINKS_LINKED) {
        if (targetId != null) for (row in linkCandidates) {
            val key = row.fileName to row.lineIndex
            if (key == selfKey) continue
            fun linkIn(text: String) = orgInlineLinks(text).firstOrNull { inline ->
                val parsed = OrgLinkParser.parse(inline.target, row.fileName)
                parsed is OrgLinkTarget.Id && parsed.id == targetId
            }
            val bodyLink = linkIn(row.body)
            val titleLink = if (bodyLink == null) linkIn(row.title) else null
            val link = bodyLink ?: titleLink ?: continue
            linked += LinkedReferenceHit(
                fileName = row.fileName,
                lineIndex = row.lineIndex,
                orgId = row.orgId,
                customId = row.customId,
                crumb = crumbs[key].orEmpty(),
                body = row.body,
                matchedTarget = link.target,
                title = row.title,
                inTitle = bodyLink == null,
            )
            linkedKeys += key
        }
    }

    val unlinked = mutableListOf<UnlinkedMentionHit>()
    PerfTrace.section(PerfTrace.ROAM_BACKLINKS_UNLINKED) {
        if (title.isNotBlank()) for (row in mentionCandidates) {
            val key = row.fileName to row.lineIndex
            if (key == selfKey || key in linkedKeys) continue
            var inTitle = false
            var idx = orgInlinePlainText(row.body).indexOf(title, ignoreCase = true)
            if (idx < 0) {
                idx = orgInlinePlainText(row.title).indexOf(title, ignoreCase = true)
                if (idx < 0) continue
                inTitle = true
            }
            unlinked += UnlinkedMentionHit(
                fileName = row.fileName,
                lineIndex = row.lineIndex,
                orgId = row.orgId,
                customId = row.customId,
                crumb = crumbs[key].orEmpty(),
                body = row.body,
                plainTextRange = idx until (idx + title.length),
                title = row.title,
                inTitle = inTitle,
            )
        }
    }

    val linkedByFile = linked.groupBy { it.fileName }
        .toSortedMap()
        .map { (file, hits) -> LinkedReferenceFileGroup(file, hits) }

    return LinkedReferencesResult(linkedByFile, unlinked)
}
