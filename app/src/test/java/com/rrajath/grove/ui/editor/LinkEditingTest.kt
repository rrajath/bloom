package com.rrajath.grove.ui.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.rrajath.grove.org.OrgLinkParser
import com.rrajath.grove.org.OrgLinkTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkEditingTest {

    // --- insertHttpsLink ---

    @Test
    fun `https link with no selection inserts scheme and description, cursor after scheme`() {
        val result = insertHttpsLink(TextFieldValue("see ", TextRange(4)))

        assertEquals("see [[https://][description]]", result.text)
        // "see [[" is 6 chars, "https://" is 8 → cursor at 14, right after the scheme.
        assertEquals(TextRange(14), result.selection)
    }

    @Test
    fun `https link consumes the selection as the description`() {
        // "my note" spans indices 4..11 of "See my note here".
        val result = insertHttpsLink(TextFieldValue("See my note here", TextRange(4, 11)))

        assertEquals("See [[https://][my note]] here", result.text)
        assertEquals(TextRange(14), result.selection)
    }

    @Test
    fun `https link handles a reversed selection`() {
        val result = insertHttpsLink(TextFieldValue("See my note here", TextRange(11, 4)))

        assertEquals("See [[https://][my note]] here", result.text)
        assertEquals(TextRange(14), result.selection)
    }

    // --- insertLinkFromToolbar (tap dispatcher) ---

    @Test
    fun `toolbar tap with no selection inserts the neutral link template`() {
        val result = insertLinkFromToolbar(TextFieldValue("see ", TextRange(4)))

        assertEquals("see [[link][description]]", result.text)
        // "link" is selected so the URL can be typed over it.
        assertEquals(TextRange(6, 10), result.selection)
    }

    @Test
    fun `toolbar tap with a selection inserts the https scaffold`() {
        val result = insertLinkFromToolbar(TextFieldValue("See my note here", TextRange(4, 11)))

        assertEquals("See [[https://][my note]] here", result.text)
        assertEquals(TextRange(14), result.selection)
    }

    // --- insertLinkFromToolbar with a URL on the clipboard ---

    @Test
    fun `a clipboard url becomes the target, the selection becomes the description`() {
        val result = insertLinkFromToolbar(
            TextFieldValue("See my note here", TextRange(4, 11)),
            clipboardText = "https://example.com/page",
        )

        assertEquals("See [[https://example.com/page][my note]] here", result.text)
        // Cursor parked right after the closing "]]".
        assertEquals(TextRange("See [[https://example.com/page][my note]]".length), result.selection)
    }

    @Test
    fun `a clipboard url is trimmed of surrounding whitespace before use`() {
        val result = insertLinkFromToolbar(
            TextFieldValue("x", TextRange(0, 1)),
            clipboardText = "  https://example.com \n",
        )

        assertEquals("[[https://example.com][x]]", result.text)
    }

    @Test
    fun `a clipboard url with no selection leaves the description placeholder selected`() {
        val result = insertLinkFromToolbar(
            TextFieldValue("see ", TextRange(4)),
            clipboardText = "https://example.com",
        )

        assertEquals("see [[https://example.com][description]]", result.text)
        val descStart = "see [[https://example.com][".length
        assertEquals(TextRange(descStart, descStart + "description".length), result.selection)
    }

    @Test
    fun `clipboard text that is not url-shaped falls back to the https scaffold`() {
        val result = insertLinkFromToolbar(
            TextFieldValue("See my note here", TextRange(4, 11)),
            clipboardText = "just some copied prose",
        )

        assertEquals("See [[https://][my note]] here", result.text)
    }

    // --- looksLikePasteableUrl ---

    @Test
    fun `looksLikePasteableUrl accepts explicit schemes, mailto and www hosts`() {
        assertEquals(true, looksLikePasteableUrl("https://example.com"))
        assertEquals(true, looksLikePasteableUrl("http://a.b/c?d=e&f=g"))
        assertEquals(true, looksLikePasteableUrl("ftp://files.example.com/x"))
        assertEquals(true, looksLikePasteableUrl("mailto:me@example.com"))
        assertEquals(true, looksLikePasteableUrl("www.example.com/page"))
    }

    @Test
    fun `looksLikePasteableUrl rejects bare domains, prose and blanks`() {
        assertEquals(false, looksLikePasteableUrl("example.com"))
        assertEquals(false, looksLikePasteableUrl("see https://example.com for details"))
        assertEquals(false, looksLikePasteableUrl("Reticulating splines"))
        assertEquals(false, looksLikePasteableUrl(""))
        assertEquals(false, looksLikePasteableUrl("   "))
    }

    // --- collapseDoubledScheme ---

    @Test
    fun `collapse folds a pasted https over the pre-inserted https`() {
        // Cursor was after "[[https://", user pasted "https://example.com".
        val text = "[[https://https://example.com][description]]"
        val cursor = "[[https://https://example.com".length
        val result = collapseDoubledScheme(text, cursor)!!

        assertEquals("[[https://example.com][description]]", result.text)
        assertEquals("[[https://example.com".length, result.cursor)
    }

    @Test
    fun `collapse lets a pasted http win over the pre-inserted https`() {
        val text = "[[https://http://insecure.example][x]]"
        val result = collapseDoubledScheme(text, text.indexOf(']'))!!

        assertEquals("[[http://insecure.example][x]]", result.text)
    }

    @Test
    fun `collapse folds https over a pasted https-prefixed url`() {
        val text = "[[http://https://example.com]]"
        val result = collapseDoubledScheme(text, 4)!!

        assertEquals("[[https://example.com]]", result.text)
        // Cursor sat inside the removed "http://" span → clamps to the scheme start.
        assertEquals(2, result.cursor)
    }

    @Test
    fun `collapse is a no-op for a single scheme`() {
        assertNull(collapseDoubledScheme("[[https://example.com][d]]", 10))
        assertNull(collapseDoubledScheme("plain text with https:// in it", 5))
    }

    // --- relativeOrgPath ---

    @Test
    fun `relative path within the same directory is just the filename`() {
        assertEquals("projects.org", relativeOrgPath("work/journal.org", "work/projects.org"))
    }

    @Test
    fun `relative path from the vault root into a subdirectory`() {
        assertEquals("work/projects.org", relativeOrgPath("inbox.org", "work/projects.org"))
    }

    @Test
    fun `relative path from a subdirectory to the vault root`() {
        assertEquals("../inbox.org", relativeOrgPath("work/acme.org", "inbox.org"))
        assertEquals("../../inbox.org", relativeOrgPath("work/clients/acme.org", "inbox.org"))
    }

    @Test
    fun `relative path across sibling directories`() {
        assertEquals("../notes/b.org", relativeOrgPath("work/a.org", "notes/b.org"))
    }

    @Test
    fun `relative path climbs out of a deeper directory`() {
        assertEquals("../shared.org", relativeOrgPath("work/clients/acme.org", "work/shared.org"))
    }

    // --- resilientHeadingTarget ---

    @Test
    fun `resilient target prefers the id over the custom id`() {
        assertEquals(
            HeadingLinkTarget.ById("abc-123"),
            resilientHeadingTarget(id = "abc-123", customId = "design", relPath = null),
        )
    }

    @Test
    fun `resilient target falls back to the custom id`() {
        assertEquals(
            HeadingLinkTarget.ByCustomId("design", relPath = "projects.org"),
            resilientHeadingTarget(id = null, customId = "design", relPath = "projects.org"),
        )
    }

    // --- formatHeadingLink ---

    @Test
    fun `format id link, no description`() {
        assertEquals("[[id:abc-123]]", formatHeadingLink(HeadingLinkTarget.ById("abc-123"), null))
    }

    @Test
    fun `format id link with a description`() {
        assertEquals(
            "[[id:abc-123][the design]]",
            formatHeadingLink(HeadingLinkTarget.ById("abc-123"), "the design"),
        )
    }

    @Test
    fun `format same-file custom id link`() {
        assertEquals(
            "[[#kyoto-day-2]]",
            formatHeadingLink(HeadingLinkTarget.ByCustomId("kyoto-day-2", relPath = null), null),
        )
    }

    @Test
    fun `format cross-file custom id link`() {
        assertEquals(
            "[[file:../trips/japan.org::#kyoto-day-2]]",
            formatHeadingLink(HeadingLinkTarget.ByCustomId("kyoto-day-2", "../trips/japan.org"), null),
        )
    }

    @Test
    fun `format same-file heading name link`() {
        assertEquals(
            "[[*Weekly Review][notes]]",
            formatHeadingLink(HeadingLinkTarget.ByName("Weekly Review", relPath = null), "notes"),
        )
    }

    @Test
    fun `format cross-file heading name link`() {
        assertEquals(
            "[[file:projects.org::*Design]]",
            formatHeadingLink(HeadingLinkTarget.ByName("Design", "projects.org"), null),
        )
    }

    // --- formatFileLink ---

    @Test
    fun `format file link, no description`() {
        assertEquals("[[file:projects.org]]", formatFileLink("projects.org", null))
    }

    @Test
    fun `format file link with a description`() {
        assertEquals(
            "[[file:../trips/japan.org][Japan trip]]",
            formatFileLink("../trips/japan.org", "Japan trip"),
        )
    }

    @Test
    fun `format file link treats a blank description as none`() {
        assertEquals("[[file:notes.org]]", formatFileLink("notes.org", ""))
    }

    // --- round-trips through OrgLinkParser ---

    /** Pull the target part out of a `[[target]]` / `[[target][desc]]` string. */
    private fun target(link: String, currentFile: String) =
        OrgLinkParser.parse(link.removePrefix("[[").substringBefore("]"), currentFile)

    @Test
    fun `emitted id link parses back to an Id target`() {
        val link = formatHeadingLink(HeadingLinkTarget.ById("abc-123"), null)
        assertEquals(OrgLinkTarget.Id("abc-123"), target(link, "notes.org"))
    }

    @Test
    fun `emitted same-file heading link parses back to a Heading target`() {
        val link = formatHeadingLink(HeadingLinkTarget.ByName("Weekly Review", relPath = null), null)
        assertEquals(OrgLinkTarget.Heading("Weekly Review"), target(link, "notes.org"))
    }

    @Test
    fun `emitted cross-file heading link resolves to the right file and heading`() {
        val rel = relativeOrgPath("work/a.org", "notes/b.org")
        val link = formatHeadingLink(HeadingLinkTarget.ByName("Some target", rel), null)
        assertEquals(
            OrgLinkTarget.FileHeading("notes/b.org", "Some target"),
            target(link, "work/a.org"),
        )
    }

    @Test
    fun `emitted cross-file custom id link resolves to the right file`() {
        val rel = relativeOrgPath("work/clients/acme.org", "work/projects.org")
        val link = formatHeadingLink(HeadingLinkTarget.ByCustomId("design", rel), null)
        assertEquals(
            OrgLinkTarget.FileCustomId("work/projects.org", "design"),
            target(link, "work/clients/acme.org"),
        )
    }

    @Test
    fun `emitted cross-file link parses back to a File target`() {
        val rel = relativeOrgPath("work/a.org", "notes/b.org")
        val link = formatFileLink(rel, "the notes")
        assertEquals(OrgLinkTarget.File("notes/b.org"), target(link, "work/a.org"))
    }

    @Test
    fun `emitted same-file link parses back to the file being edited`() {
        val link = formatFileLink("journal.org", null)
        assertEquals(OrgLinkTarget.File("work/journal.org"), target(link, "work/journal.org"))
    }
}
