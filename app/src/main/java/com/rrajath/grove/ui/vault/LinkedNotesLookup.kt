package com.rrajath.grove.ui.vault

import com.rrajath.grove.linkednotes.LookupSection
import com.rrajath.grove.ui.editor.AutoLinkHeadingSuggestion
import com.rrajath.grove.ui.editor.AutoLinkSuggestion
import java.text.Collator

/** One node row in the Linked Notes Lookup sheet. [fileTitle] is the containing file's title (heading rows' secondary text). */
data class LookupRow(
    val node: AutoLinkSuggestion,
    val fileTitle: String,
) {
    val isHeading: Boolean get() = node is AutoLinkHeadingSuggestion
}

/** How a section header is labelled; resolved to text by the sheet. */
sealed interface LookupSectionTitle {
    data object Recent : LookupSectionTitle

    /** The linked notes folder's last path segment, or null for "Whole vault" (shown as "Linked notes"). */
    data class Folder(val name: String?) : LookupSectionTitle

    /** The Dailies folder's last path segment. */
    data class Dailies(val name: String) : LookupSectionTitle
}

data class LookupSectionUi(
    val section: LookupSection,
    val title: LookupSectionTitle,
    val rows: List<LookupRow>,
    /** Shown open: not collapsed, or any query typed. */
    val expanded: Boolean,
)

data class LookupContent(
    /** Non-empty sections only, in sheet order: Recent, folder, Dailies. */
    val sections: List<LookupSectionUi>,
    val query: String,
) {
    /** Nothing to list: the "No matching notes" state. */
    val isEmpty: Boolean get() = sections.isEmpty()
}

/**
 * The sorted, sectioned node lists for one index snapshot. Built once per (index,
 * folder, Dailies directory) on a background thread; typing only filters these.
 */
class LookupSections(
    val folderName: String?,
    val dailiesName: String?,
    val folderRows: List<LookupRow>,
    val dailiesRows: List<LookupRow>,
    /** Every node by its `:ID:`; the first one wins if two share an id. */
    val byId: Map<String, LookupRow>,
)

/**
 * Splits the linked notes node [index] into the folder and Dailies sections (design D4).
 *
 * @param folder the linked notes folder, vault-relative ("" = Whole vault).
 * @param dailiesDir the Dailies location, vault-relative, or null when not set. Equal to
 *   [folder] means "the folder itself": no Dailies section then.
 * @param fileTitles each file's display title, for heading rows' secondary text.
 */
fun buildLookupSections(
    index: List<AutoLinkSuggestion>,
    folder: String,
    dailiesDir: String?,
    fileTitles: Map<String, String>,
    collator: Collator = lookupCollator(),
): LookupSections {
    val dailies = dailiesDir?.trim('/')?.takeIf { it.isNotEmpty() && it != folder.trim('/') }
    val folderRows = ArrayList<LookupRow>()
    val dailiesRows = ArrayList<LookupRow>()
    val byId = HashMap<String, LookupRow>()
    for (node in index) {
        val row = LookupRow(node, fileTitles[node.fileName] ?: node.fileName.substringAfterLast('/').removeSuffix(".org"))
        byId.putIfAbsent(node.id, row)
        if (dailies != null && node.fileName.startsWith("$dailies/")) dailiesRows.add(row) else folderRows.add(row)
    }
    val order = lookupOrder(collator)
    folderRows.sortWith(order)
    dailiesRows.sortWith(order)
    return LookupSections(
        folderName = folder.trim('/').takeIf { it.isNotEmpty() }?.substringAfterLast('/'),
        dailiesName = dailies?.substringAfterLast('/'),
        folderRows = folderRows,
        dailiesRows = dailiesRows,
        byId = byId,
    )
}

/**
 * The sheet's content for [recentIds], [query] and [collapsed] over [sections]. Recent
 * rows are looked up by id, so a renamed or moved node shows its current title and a
 * deleted one drops out. A typed [query] filters every section by title (lowercase
 * substring) and shows each matching section open.
 */
fun sectionNodes(
    sections: LookupSections,
    recentIds: List<String>,
    query: String,
    collapsed: Set<LookupSection>,
): LookupContent {
    val q = query.trim().lowercase()
    fun List<LookupRow>.matching() = if (q.isEmpty()) this else filter { it.node.titleLower.contains(q) }
    fun ui(section: LookupSection, title: LookupSectionTitle, rows: List<LookupRow>) =
        rows.matching().takeIf { it.isNotEmpty() }
            ?.let { LookupSectionUi(section, title, it, expanded = q.isNotEmpty() || section !in collapsed) }

    val recent = recentIds.distinct().mapNotNull { sections.byId[it] }
    return LookupContent(
        sections = listOfNotNull(
            ui(LookupSection.RECENT, LookupSectionTitle.Recent, recent),
            ui(LookupSection.FOLDER, LookupSectionTitle.Folder(sections.folderName), sections.folderRows),
            sections.dailiesName?.let { ui(LookupSection.DAILIES, LookupSectionTitle.Dailies(it), sections.dailiesRows) },
        ),
        query = query,
    )
}

/** Both steps at once ([buildLookupSections] then [sectionNodes]); the ViewModel memoizes the first. */
fun sectionNodes(
    index: List<AutoLinkSuggestion>,
    folder: String,
    dailiesDir: String?,
    fileTitles: Map<String, String>,
    recentIds: List<String>,
    query: String,
    collapsed: Set<LookupSection>,
    collator: Collator = lookupCollator(),
): LookupContent = sectionNodes(buildLookupSections(index, folder, dailiesDir, fileTitles, collator), recentIds, query, collapsed)

/** The device locale's collation, ignoring case and accents (PRIMARY strength). */
fun lookupCollator(locale: java.util.Locale = java.util.Locale.getDefault()): Collator =
    Collator.getInstance(locale).apply { strength = Collator.PRIMARY }

/** Title by [collator], then file path, then line (a file node before its headings). */
private fun lookupOrder(collator: Collator): Comparator<LookupRow> =
    Comparator<LookupRow> { a, b -> collator.compare(a.node.title, b.node.title) }
        .thenBy { it.node.fileName }
        .thenBy { (it.node as? AutoLinkHeadingSuggestion)?.lineIndex ?: -1 }
