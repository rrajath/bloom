package com.rrajath.grove.ui.vault

import com.rrajath.grove.PerfTrace
import com.rrajath.grove.data.BacklinkRow
import com.rrajath.grove.data.NoteOutlineRow
import com.rrajath.grove.linkednotes.LinkedNotesScope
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
    /** Links from files inside the linked notes folder, grouped by file. */
    val linkedByFile: List<LinkedReferenceFileGroup>,
    /** Plain-text mentions, only from files inside the folder. */
    val unlinked: List<UnlinkedMentionHit>,
    /** Links from files outside the folder, grouped by file; listed after [linkedByFile]. */
    val outsideLinked: List<LinkedReferenceFileGroup> = emptyList(),
    /** The folder [outsideLinked] is outside of, vault-relative, for its group header. */
    val folder: String = "",
) {
    /** Every linked hit, in the folder or outside it, as the Linked pill counts them. */
    val linkedCount: Int get() = linkedByFile.sumOf { it.hits.size } + outsideLinked.sumOf { it.hits.size }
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
    (result.linkedByFile.map { it.fileName } + result.outsideLinked.map { it.fileName } + result.unlinked.map { it.fileName })
        .distinct().sorted()

/** [result] with each hit's crumb filled in from [crumbs] (see [buildOwnPathCrumbs]). */
fun withCrumbs(result: LinkedReferencesResult, crumbs: Map<Pair<String, Int>, String>): LinkedReferencesResult {
    fun List<LinkedReferenceFileGroup>.crumbed() = map { group ->
        group.copy(hits = group.hits.map { it.copy(crumb = crumbs[it.fileName to it.lineIndex].orEmpty()) })
    }
    return result.copy(
        linkedByFile = result.linkedByFile.crumbed(),
        outsideLinked = result.outsideLinked.crumbed(),
        unlinked = result.unlinked.map { it.copy(crumb = crumbs[it.fileName to it.lineIndex].orEmpty()) },
    )
}

/**
 * [result] limited to the linked notes [scope] (design §3): links from files
 * in the folder stay in [LinkedReferencesResult.linkedByFile], links from
 * files outside it move to [LinkedReferencesResult.outsideLinked], and
 * mentions outside it are dropped, as org-roam only searches its directory.
 * Excluded files (conflict copies, `.stversions/`, attachment folders) are
 * dropped from both halves. With "Whole vault" every file is in the folder,
 * so there is never an outside group. Empty while [scope] is inactive.
 */
fun scopeLinkedReferences(result: LinkedReferencesResult, scope: LinkedNotesScope): LinkedReferencesResult {
    if (!scope.isActive) return LinkedReferencesResult.EMPTY
    return LinkedReferencesResult(
        linkedByFile = result.linkedByFile.filter { scope.inScope(it.fileName) },
        unlinked = result.unlinked.filter { scope.inScope(it.fileName) },
        outsideLinked = result.linkedByFile.filter { scope.outsideFolder(it.fileName) },
        folder = scope.folder.orEmpty(),
    )
}

/** Escapes `%`, `_`, and `\` in [s] so it can be passed as a literal LIKE needle with `ESCAPE '\\'`. */
fun escapeLikeNeedle(s: String): String =
    s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

/**
 * Every `[[id:targetId]]` link elsewhere in the vault that actually resolves
 * to this note (heading or whole file), grouped by source file, plus every
 * other note whose heading title or body plainly mentions [title] without
 * linking to it. Both halves look at the title as well as the body, as
 * org-roam does (it scans the whole file). [selfKey] excludes the note itself
 * from both, and so does `ROAM_EXCLUDE` on a candidate. Not yet limited to the
 * linked notes folder: see [scopeLinkedReferences]. Pure over pre-fetched
 * data (see `IndexDao.notesWithTextContaining`) so it's JVM-testable without
 * a database.
 *
 * [linkCandidates] and [mentionCandidates] only need to contain the
 * substring -- this does the precise parse (via [OrgLinkParser]) that turns a
 * substring hit into a real backlink, filtering out coincidental matches
 * (e.g. an unrelated `id:` fragment that isn't actually inside `[[ ]]`).
 *
 * The same steps the loader runs, minus the concurrency: [splitMentionCandidates],
 * [linkedHits] and [unlinkedHits], joined by [mergeLinkedReferences].
 */
fun computeLinkedReferences(
    targetId: String?,
    title: String,
    selfKey: Pair<String, Int>,
    linkCandidates: List<BacklinkRow>,
    mentionCandidates: List<BacklinkRow>,
    crumbs: Map<Pair<String, Int>, String>,
): LinkedReferencesResult {
    val split = splitMentionCandidates(targetId, mentionCandidates)
    val linked = linkedHits(targetId, selfKey, linkCandidates, crumbs)
    val plain = unlinkedHits(title, selfKey, split.plain, crumbs)
    return mergeLinkedReferences(linked, plain, unlinkedHits(title, selfKey, split.maybeLinked, crumbs), mentionCandidates)
}

/**
 * [candidates] split by whether their raw text holds `id:<targetId>`: only
 * those ([maybeLinked]) can turn out to be linked, so the unlinked pass can
 * match the rest ([plain]) without waiting for the linked half.
 */
class MentionCandidates(val plain: List<BacklinkRow>, val maybeLinked: List<BacklinkRow>)

fun splitMentionCandidates(targetId: String?, candidates: List<BacklinkRow>): MentionCandidates {
    if (targetId == null) return MentionCandidates(candidates, emptyList())
    val needle = "id:$targetId" // i18n: org link syntax
    val (maybe, plain) = candidates.partition {
        it.body.contains(needle, ignoreCase = true) || it.title.contains(needle, ignoreCase = true)
    }
    return MentionCandidates(plain, maybe)
}

/** The linked half of [computeLinkedReferences]: rows of [candidates] holding a link that resolves to [targetId]. */
fun linkedHits(
    targetId: String?,
    selfKey: Pair<String, Int>,
    candidates: List<BacklinkRow>,
    crumbs: Map<Pair<String, Int>, String>,
): List<LinkedReferenceHit> {
    val linked = mutableListOf<LinkedReferenceHit>()
    // Each step always emits its section, even with nothing to do, so the
    // benchmark sees every step on every load.
    PerfTrace.section(PerfTrace.LINKED_NOTES_BACKLINKS_LINKED) {
        if (targetId != null) for (row in candidates) {
            val key = row.fileName to row.lineIndex
            if (key == selfKey || row.roamExclude) continue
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
        }
    }
    return linked
}

/**
 * The unlinked half of [computeLinkedReferences]: rows of [candidates] whose
 * plain text mentions [title]. Doesn't know the linked half: the caller
 * runs it on [splitMentionCandidates]'s plain rows beside the linked half,
 * then on the maybe-linked rest, and [mergeLinkedReferences] drops those that link.
 */
fun unlinkedHits(
    title: String,
    selfKey: Pair<String, Int>,
    candidates: List<BacklinkRow>,
    crumbs: Map<Pair<String, Int>, String>,
): List<UnlinkedMentionHit> {
    val unlinked = mutableListOf<UnlinkedMentionHit>()
    if (title.isNotBlank()) for (row in candidates) {
        val key = row.fileName to row.lineIndex
        if (key == selfKey || row.roamExclude) continue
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
    return unlinked
}

/**
 * Groups [linked] by file and joins the unlinked mentions: all of [plain],
 * plus those of [maybeLinked] from notes that turned out not to link.
 * Mentions keep the order of [candidates], the mention lookup's rows.
 */
fun mergeLinkedReferences(
    linked: List<LinkedReferenceHit>,
    plain: List<UnlinkedMentionHit>,
    maybeLinked: List<UnlinkedMentionHit>,
    candidates: List<BacklinkRow>,
): LinkedReferencesResult {
    val linkedKeys = linked.mapTo(HashSet()) { it.fileName to it.lineIndex }
    val linkedByFile = linked.groupBy { it.fileName }
        .toSortedMap()
        .map { (file, hits) -> LinkedReferenceFileGroup(file, hits) }
    val unlinked = plain + maybeLinked.filter { (it.fileName to it.lineIndex) !in linkedKeys }
    val order = HashMap<Pair<String, Int>, Int>(candidates.size * 2)
    candidates.forEachIndexed { i, row -> order.putIfAbsent(row.fileName to row.lineIndex, i) }
    return LinkedReferencesResult(linkedByFile, unlinked.sortedBy { order[it.fileName to it.lineIndex] ?: Int.MAX_VALUE })
}
