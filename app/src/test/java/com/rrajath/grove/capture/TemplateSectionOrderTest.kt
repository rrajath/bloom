package com.rrajath.grove.capture

import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import org.junit.Assert.assertEquals
import org.junit.Test

/** The capture picker's order (spec: capture-templates "Capture picker groups by section"). */
class TemplateSectionOrderTest {

    private fun t(id: String, kind: TemplateKind) = CaptureTemplate(
        id = id, name = id, targetFile = "inbox.org", location = TargetLocation.BottomOfFile, template = "* %?", kind = kind,
    )

    private val stored = listOf(
        t("daily-1", TemplateKind.DAILY),
        t("org-1", TemplateKind.PLAIN),
        t("roam-1", TemplateKind.ROAM_NODE),
        t("org-2", TemplateKind.PLAIN),
        t("daily-2", TemplateKind.DAILY),
        t("roam-2", TemplateKind.ROAM_NODE),
    )

    @Test
    fun `picker lists org then roam then dailies, each in configured order`() {
        assertEquals(
            listOf("org-1", "org-2", "roam-1", "roam-2", "daily-1", "daily-2"),
            stored.forPicker(LinkedNotesFeatures(nodes = true, dailies = true, backlinks = false, suggestions = false, openWholeFile = false)).map { it.id },
        )
    }

    @Test
    fun `picker drops roam and dailies templates while no linked notes folder is picked`() {
        assertEquals(listOf("org-1", "org-2"), stored.forPicker(LinkedNotesFeatures.None).map { it.id })
    }

    @Test
    fun `picker drops only dailies templates while the Dailies location is not set`() {
        assertEquals(
            listOf("org-1", "org-2", "roam-1", "roam-2"),
            stored.forPicker(LinkedNotesFeatures(nodes = true, dailies = false, backlinks = false, suggestions = false, openWholeFile = false)).map { it.id },
        )
    }

    @Test
    fun `section order keeps every template exactly once`() {
        assertEquals(stored.map { it.id }.sorted(), stored.inSectionOrder().map { it.id }.sorted())
    }
}
