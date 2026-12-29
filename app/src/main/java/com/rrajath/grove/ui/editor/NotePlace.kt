package com.rrajath.grove.ui.editor

import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.findLines
import com.rrajath.grove.ui.vault.DiffRow
import com.rrajath.grove.ui.vault.relocateHeadline
import kotlinx.collections.immutable.ImmutableList

/** Where an editor's note or region sits in one version of its file. */
data class NotePlace internal constructor(
    /** The owning heading's line; 0 when there is none. */
    val lineIndex: Int,
    val lines: IntRange,
)

/** What an editor remembers of its note from the last load or save, to find it again after the file changed. */
internal class NoteAnchor(
    val region: EditRegion?,
    /** The note's heading, or the one owning the region's drawer. */
    val heading: OrgHeadline?,
    /** The lines a note or an [EditRegion.BLOCK] held, starting at [firstLine]; unused for other regions. */
    val lines: List<String>,
    val firstLine: Int,
) {
    /**
     * The same note in [doc], or null when it is gone or can't be told apart: a wrong guess would
     * put this editor's text over someone else's.
     */
    fun find(doc: OrgDocument): NotePlace? = when (region) {
        EditRegion.WHOLE_FILE -> NotePlace(0, doc.lines.indices)
        EditRegion.INTRO -> OrgMutations.introRange(doc)?.let { NotePlace(0, it) }
        EditRegion.PREFACE -> OrgMutations.prefaceRange(doc)?.let { NotePlace(0, it) }
        EditRegion.FILE_PROPERTIES -> OrgMutations.fileDrawerRange(doc)?.let { NotePlace(0, it) }
        EditRegion.HEADING_PROPERTIES -> drawer(doc, ":PROPERTIES:")
        EditRegion.HEADING_LOGBOOK -> drawer(doc, ":LOGBOOK:")
        EditRegion.BLOCK -> {
            val start = findLines(doc.lines, lines, firstLine) ?: findLines(doc.lines, lines.take(1), firstLine)
            start?.let { OrgMutations.blockRange(doc, it) }?.let { NotePlace(0, it) }
        }
        // Unchanged lines first: they can hold more than one heading, when the user typed another.
        null -> findLines(doc.lines, lines, firstLine)?.let { NotePlace(it, it until it + lines.size) }
            ?: findHeading(doc)?.let { NotePlace(it.lineIndex, it.lineIndex until doc.subtreeEndLine(it)) }
    }

    private fun drawer(doc: OrgDocument, marker: String): NotePlace? {
        val heading = findHeading(doc) ?: return null
        return OrgMutations.headingDrawerRange(doc, heading, marker)?.let { NotePlace(heading.lineIndex, it) }
    }

    private fun findHeading(doc: OrgDocument): OrgHeadline? {
        val heading = heading ?: return null
        return heading.customId?.let(doc::findByCustomId)
            ?: heading.id?.let(doc::findById)
            ?: doc.relocateHeadline(heading.lineIndex, heading.title)
    }
}

/** This note's place, with what was added below its last line but still belongs to its heading. */
internal fun NotePlace.withAddedChildren(doc: OrgDocument): NotePlace {
    val heading = doc.headlines.firstOrNull { it.lineIndex == lineIndex } ?: return this
    return copy(lines = lines.first..maxOf(lines.last, doc.subtreeEndLine(heading) - 1))
}

/**
 * The two texts to choose between when a note with unsaved edits changed on the server: the whole
 * file as [theirs], and as it would be with this editor's text saved into it ([mine]). Lines the
 * note doesn't own are the same in both, so saving either loses nothing the user wasn't shown.
 */
data class StaleCompare internal constructor(
    val mine: String,
    val theirs: String,
    /** The file's revision when [theirs] was read; null when the file is gone. */
    internal val revision: String?,
    /** Where the note sits in [theirs], and so in [mine]; null when it was added at the end. */
    internal val place: NotePlace? = null,
    /** [mine] against [theirs]; null until it is worked out, after the comparison opened. */
    val diff: ImmutableList<DiffRow>? = null,
) {
    /**
     * Where the note sits in [saved], which is [mine] or both texts merged: from its first line to
     * the lines that follow it in [theirs].
     */
    internal fun placeIn(saved: String): NotePlace {
        val last = saved.split("\n").lastIndex
        if (place == null) {
            val first = if (revision == null) 0 else theirs.trimEnd('\n').split("\n").size
            return NotePlace(first, first..last)
        }
        val below = theirs.split("\n").lastIndex - place.lines.last
        return place.copy(lines = place.lines.first..last - below)
    }
}

/** [buffer] saved into [doc] at [place]. With no place it goes to the end, over nothing. */
internal fun OrgDocument.withBuffer(buffer: String, region: EditRegion?, place: NotePlace?): String = when {
    region == EditRegion.WHOLE_FILE -> buffer
    place == null -> text.trimEnd('\n') + "\n" + buffer.trimEnd('\n') + "\n"
    region == null -> OrgMutations.replaceSpan(this, place.lines.first, place.lines.last + 1, buffer).first
    else -> OrgMutations.replaceLines(this, place.lines, buffer)
}

/** The text an editor shows for [place]. */
internal fun OrgDocument.bufferAt(region: EditRegion?, place: NotePlace): String =
    if (region == EditRegion.WHOLE_FILE) text else OrgMutations.regionText(this, place.lines)
