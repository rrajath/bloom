package com.rrajath.grove.settings

import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Notebooks dock's fallback and picker availability rules (`notebooks-dock` spec). */
class DockActionTest {

    private val all = LinkedNotesFeatures(nodes = true, dailies = true, backlinks = true, suggestions = true, openWholeFile = true)
    private val noDailies = all.copy(dailies = false)
    private val none = LinkedNotesFeatures.None

    @Test
    fun `defaults are Search then New notebook`() {
        val s = GroveSettings()
        assertEquals(DockAction.SEARCH, s.notebooksDockLeft)
        assertEquals(DockAction.NEW_NOTEBOOK, s.notebooksDockRight)
        assertEquals(DockAction.SEARCH to DockAction.NEW_NOTEBOOK, resolveDock(s.notebooksDockLeft, s.notebooksDockRight, none))
    }

    @Test
    fun `available choices show as saved`() {
        assertEquals(DockAction.AGENDA to DockAction.DAILIES, resolveDock(DockAction.AGENDA, DockAction.DAILIES, all))
        assertEquals(
            DockAction.LINKED_NOTES_LOOKUP to DockAction.SEARCH,
            resolveDock(DockAction.LINKED_NOTES_LOOKUP, DockAction.SEARCH, all),
        )
    }

    @Test
    fun `Lookup without a folder falls back to the slot default`() {
        // Spec: import without a linked notes folder.
        assertEquals(
            DockAction.SEARCH to DockAction.NEW_NOTEBOOK,
            resolveDock(DockAction.LINKED_NOTES_LOOKUP, DockAction.NEW_NOTEBOOK, none),
        )
        assertEquals(DockAction.AGENDA to DockAction.NEW_NOTEBOOK, resolveDock(DockAction.AGENDA, DockAction.LINKED_NOTES_LOOKUP, none))
    }

    @Test
    fun `Dailies without a location falls back to the slot default`() {
        assertEquals(DockAction.SEARCH to DockAction.AGENDA, resolveDock(DockAction.DAILIES, DockAction.AGENDA, noDailies))
    }

    @Test
    fun `a left fallback that would duplicate the right shows the right default`() {
        // Spec: fallback would duplicate.
        assertEquals(DockAction.NEW_NOTEBOOK to DockAction.SEARCH, resolveDock(DockAction.DAILIES, DockAction.SEARCH, noDailies))
    }

    @Test
    fun `a right fallback that would duplicate the left shows the left default`() {
        assertEquals(
            DockAction.NEW_NOTEBOOK to DockAction.SEARCH,
            resolveDock(DockAction.NEW_NOTEBOOK, DockAction.LINKED_NOTES_LOOKUP, none),
        )
    }

    @Test
    fun `a saved choice comes back with its feature`() {
        // Spec: feature comes back. The saved value is never rewritten, so the same inputs flip back.
        assertEquals(DockAction.SEARCH, resolveDock(DockAction.DAILIES, DockAction.AGENDA, noDailies).first)
        assertEquals(DockAction.DAILIES, resolveDock(DockAction.DAILIES, DockAction.AGENDA, all).first)
    }

    @Test
    fun `invariant - the two buttons never match and an available distinct choice is kept`() {
        val featureSets = listOf(true, false).flatMap { nodes ->
            listOf(true, false).map { dailies -> none.copy(nodes = nodes, dailies = nodes && dailies) }
        }
        for (features in featureSets) for (left in DockAction.entries) for (right in DockAction.entries) {
            val (shownLeft, shownRight) = resolveDock(left, right, features)
            val case = "left=$left right=$right features=$features"
            assertNotEquals(case, shownLeft, shownRight)
            if (left != right) {
                if (dockFeatureUnavailableReason(left, features) == null) assertEquals(case, left, shownLeft)
                if (dockFeatureUnavailableReason(right, features) == null) assertEquals(case, right, shownRight)
            }
            // Never shows something unavailable.
            assertNull(case, dockFeatureUnavailableReason(shownLeft, features))
            assertNull(case, dockFeatureUnavailableReason(shownRight, features))
        }
    }

    @Test
    fun `pickers disable the other slot's choice and say why features are missing`() {
        // Spec: same option for both slots.
        val withAgendaOnRight = dockActionAvailability(all, otherSlot = DockAction.AGENDA)
        assertEquals(DockUnavailableReason.OTHER_SLOT, withAgendaOnRight[DockAction.AGENDA])
        assertEquals(listOf(DockAction.AGENDA), withAgendaOnRight.filterValues { it != null }.keys.toList())

        // Spec: Linked Notes not set up.
        val noFolder = dockActionAvailability(none, otherSlot = DockAction.NEW_NOTEBOOK)
        assertEquals(DockUnavailableReason.NEEDS_LINKED_NOTES_FOLDER, noFolder[DockAction.LINKED_NOTES_LOOKUP])
        assertEquals(DockUnavailableReason.NEEDS_DAILIES_LOCATION, noFolder[DockAction.DAILIES])

        // Spec: Dailies location not set.
        val folderOnly = dockActionAvailability(noDailies)
        assertNull(folderOnly[DockAction.LINKED_NOTES_LOOKUP])
        assertEquals(DockUnavailableReason.NEEDS_DAILIES_LOCATION, folderOnly[DockAction.DAILIES])
    }

    @Test
    fun `storage keys round-trip and unknown keys use the given default`() {
        DockAction.entries.forEach { assertEquals(it, DockAction.fromStorage(it.storageKey, DockAction.SEARCH)) }
        assertEquals(DockAction.NEW_NOTEBOOK, DockAction.fromStorage("teleport", DockAction.NEW_NOTEBOOK))
        assertEquals(DockAction.SEARCH, DockAction.fromStorage(null, DockAction.SEARCH))
    }
}
