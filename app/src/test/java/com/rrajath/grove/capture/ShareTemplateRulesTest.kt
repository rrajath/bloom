package com.rrajath.grove.capture

import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [ShareTemplateRules]: which templates the share sheet lists, and which save in one tap. */
class ShareTemplateRulesTest {

    private fun plain(body: String) = CaptureTemplate(
        id = "t",
        name = "T",
        targetFile = "inbox.org",
        location = TargetLocation.BottomOfFile,
        template = body,
    )

    private fun roam(newFile: String, body: String = "") = plain(body).copy(
        kind = TemplateKind.ROAM_NODE,
        newFileTemplate = newFile,
    )

    @Test
    fun `either shared placeholder makes a template share-capable`() {
        assertTrue(ShareTemplateRules.isShareCapable(plain("* [[%shared_url][link]]")))
        assertTrue(ShareTemplateRules.isShareCapable(plain("* %shared_text")))
        assertTrue(ShareTemplateRules.isShareCapable(plain("* [[%shared_url][%shared_text]]")))
    }

    @Test
    fun `a template with neither shared placeholder is not offered`() {
        assertFalse(ShareTemplateRules.isShareCapable(plain("* TODO %clipboard %t")))
        assertFalse(ShareTemplateRules.isShareCapable(plain("* %shared")))
    }

    @Test
    fun `clipboard alongside a shared placeholder is still offered`() {
        assertTrue(ShareTemplateRules.isShareCapable(plain("* %shared_url\n%clipboard")))
    }

    @Test
    fun `a shared placeholder inside a prompt label does not count`() {
        assertFalse(ShareTemplateRules.isShareCapable(plain("* %^{Paste %shared_url here}")))
    }

    @Test
    fun `roam templates are judged by their new-file template`() {
        assertTrue(ShareTemplateRules.isShareCapable(roam(newFile = "#+title: %?\n%shared_url")))
        assertFalse(ShareTemplateRules.isShareCapable(roam(newFile = "#+title: %?", body = "%shared_url")))
    }

    @Test
    fun `only a template that expands shared_url uses the shared link`() {
        assertTrue(ShareTemplateRules.usesSharedUrl(plain("* [[%shared_url][%shared_text]]")))
        assertFalse(ShareTemplateRules.usesSharedUrl(plain("* %shared_text")))
        assertFalse(ShareTemplateRules.usesSharedUrl(plain("* %^{Paste %shared_url here} %shared_text")))
        assertTrue(ShareTemplateRules.usesSharedUrl(roam(newFile = "#+title: %?\n%shared_url")))
        assertFalse(ShareTemplateRules.usesSharedUrl(roam(newFile = "#+title: %?\n%shared_text", body = "%shared_url")))
    }

    @Test
    fun `a template with no input tokens saves in one tap`() {
        assertFalse(ShareTemplateRules.needsInput(plain("* [[%shared_url][%shared_text]] :link:\n%U")))
        assertFalse(ShareTemplateRules.needsInput(plain("* %shared_text\n%clipboard")))
    }

    @Test
    fun `each input token sends the template to the editor`() {
        assertTrue(ShareTemplateRules.needsInput(plain("* %shared_url %?")))
        assertTrue(ShareTemplateRules.needsInput(plain("* %shared_url %cursor")))
        assertTrue(ShareTemplateRules.needsInput(plain("* %shared_url %^{Why read this?}")))
    }

    @Test
    fun `a roam node always needs input even without input tokens`() {
        assertTrue(ShareTemplateRules.needsInput(roam(newFile = "#+title: %shared_text\n%shared_url")))
    }

    @Test
    fun `tokens follow expansion tokenizing`() {
        assertEquals(
            listOf("%shared_text", PlaceholderExpander.PROMPT_TOKEN, "%id", "%?"),
            PlaceholderExpander.tokens("50% %shared_text %^{A %? label} %idea %?"),
        )
    }

    @Test
    fun `the sheet lists share-capable templates in section order`() {
        // Configured Dailies, org, Roam node; the sheet shows org, Roam node, Dailies.
        val journalLink = plain("").copy(
            id = "journal-link", name = "Journal link", kind = TemplateKind.DAILY,
            filenamePattern = "%<%Y-%m-%d>", newFileTemplate = "* %time [[%shared_url]] %?",
        )
        val readingList = plain("* [[%shared_url][%shared_text]]").copy(id = "reading", name = "Reading List")
        val literature = roam("#+title: %?\n%shared_url").copy(id = "lit", name = "Literature note")
        val todo = plain("* TODO %?").copy(id = "todo", name = "Todo")
        val sheet = ShareTemplateRules.sheetTemplates(listOf(journalLink, readingList, todo, literature), LinkedNotesFeatures(nodes = true, dailies = true, backlinks = false, suggestions = false, openWholeFile = false))
        assertEquals(listOf("Reading List", "Literature note", "Journal link"), sheet.map { it.name })
        assertEquals(listOf("Reading List"), ShareTemplateRules.sheetTemplates(listOf(journalLink, readingList, literature), LinkedNotesFeatures.None).map { it.name })
    }

    @Test
    fun `a dailies template is judged by its new-file template and always opens the editor`() {
        val daily = plain("").copy(kind = TemplateKind.DAILY, newFileTemplate = "#+title: %date\n* [[%shared_url]]")
        assertTrue(ShareTemplateRules.isShareCapable(daily))
        assertTrue(ShareTemplateRules.needsInput(daily))
    }
}
