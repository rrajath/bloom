package com.rrajath.grove.linkednotes

import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scope's state, path membership, exclusions, node keys and folder-relative resolution. */
class LinkedNotesScopeTest {

    private fun orgRoam(folder: String?, exists: Boolean = true, attach: AttachConfig = AttachConfig.Default) =
        LinkedNotesScope.of(
            GroveSettings(linkedNotesSystem = LinkedNotesSystem.ORG_ROAM, orgRoamFolder = folder),
            folderExists = { exists },
            attach = attach,
        )

    private val roam = orgRoam("org-roam")
    private val wholeVault = orgRoam("")

    // --- state ---

    @Test
    fun `system Off is inactive whatever the folder`() {
        val scope = LinkedNotesScope.of(
            GroveSettings(linkedNotesSystem = LinkedNotesSystem.OFF, orgRoamFolder = "org-roam"),
            folderExists = { true },
            attach = AttachConfig.Default,
        )
        assertEquals(LinkedNotesState.Off, scope.state)
        assertFalse(scope.isActive)
        assertFalse(scope.inScope("org-roam/a.org"))
    }

    @Test
    fun `Org-roam with no folder picked is inactive`() {
        val scope = orgRoam(null)
        assertEquals(LinkedNotesState.NoFolder, scope.state)
        assertFalse(scope.inScope("a.org"))
    }

    @Test
    fun `a picked folder that is not on disk stays active, with exists false`() {
        val scope = orgRoam("org-roam", exists = false)
        assertEquals(LinkedNotesState.Active("org-roam", exists = false), scope.state)
        assertTrue(scope.isActive)
        assertTrue(scope.inScope("org-roam/a.org"))
        assertEquals("org-roam", scope.folder)
    }

    @Test
    fun `whole vault always exists`() {
        val scope = orgRoam("", exists = false)
        assertEquals(LinkedNotesState.Active(""), scope.state)
    }

    @Test
    fun `a stored folder with stray slashes is normalized`() {
        assertEquals(LinkedNotesState.Active("notes/roam"), orgRoam("/notes/roam/").state)
    }

    // --- membership ---

    @Test
    fun `whole vault takes every file, at any depth`() {
        assertTrue(wholeVault.inScope("projects.org"))
        assertTrue(wholeVault.inScope("projects/plan.org"))
        assertTrue(wholeVault.inScope("a/b/c/d.org"))
    }

    @Test
    fun `files under the folder are in scope, files outside it are not`() {
        assertTrue(roam.inScope("org-roam/idea.org"))
        assertTrue(roam.inScope("org-roam/daily/2026-12-16.org"))
        assertFalse(roam.inScope("projects.org"))
        assertFalse(roam.inScope("notes/org-roam/idea.org"))
    }

    @Test
    fun `the folder match is on whole segments, so a sibling sharing the prefix is out`() {
        assertFalse(roam.inScope("org-roam2/idea.org"))
        assertFalse(roam.inScope("org-roam.org"))
        assertFalse("the folder itself is not a file", roam.inScope("org-roam"))
    }

    @Test
    fun `Syncthing conflict copies are excluded, in the folder and in the whole vault`() {
        val copy = "org-roam/idea.sync-conflict-20261201-120000-ABC.org"
        assertFalse(roam.inScope(copy))
        assertFalse(wholeVault.inScope("idea.sync-conflict-20261201-120000-ABC.org"))
        assertTrue(roam.inScope("org-roam/idea.org"))
    }

    @Test
    fun `anything under stversions is excluded`() {
        assertFalse(wholeVault.inScope(".stversions/idea~20261201-120000.org"))
        assertFalse(roam.inScope("org-roam/.stversions/idea.org"))
    }

    @Test
    fun `files under the default data attachment directory are excluded at any depth`() {
        assertFalse(wholeVault.inScope("data/ab/cdef/notes.org"))
        assertFalse(roam.inScope("org-roam/data/ab/cdef/notes.org"))
        assertTrue("a file merely named data is fine", roam.inScope("org-roam/data.org"))
    }

    @Test
    fun `a vault-root attachment folder is excluded, and only at the root`() {
        val scope = orgRoam("", attach = AttachConfig.forFolder("/attach/"))
        assertFalse(scope.inScope("attach/ab/cdef/notes.org"))
        assertTrue(scope.inScope("projects/attach/notes.org"))
        assertFalse("data stays an attach root", scope.inScope("data/ab/x.org"))
    }

    @Test
    fun `a relative attachment folder is excluded next to any note`() {
        val scope = orgRoam("org-roam", attach = AttachConfig.forFolder("files/"))
        assertFalse(scope.inScope("org-roam/files/ab/notes.org"))
        assertFalse(scope.inScope("org-roam/sub/files/ab/notes.org"))
        assertTrue(scope.inScope("org-roam/filesystem.org"))
    }

    @Test
    fun `scopes with the same inputs are equal, so a StateFlow does not re-emit them`() {
        assertEquals(orgRoam("org-roam"), orgRoam("org-roam"))
        assertFalse(orgRoam("org-roam") == orgRoam("org-roam", attach = AttachConfig.forFolder("files/")))
    }

    // --- node keys ---

    @Test
    fun `nodeKey is the ID only for an in-scope, non-excluded file or heading`() {
        assertEquals("abc", roam.nodeKey("org-roam/idea.org", "abc", excluded = false))
        assertNull("outside the folder", roam.nodeKey("projects.org", "abc", excluded = false))
        assertNull("ROAM_EXCLUDE", roam.nodeKey("org-roam/idea.org", "abc", excluded = true))
        assertNull("no ID", roam.nodeKey("org-roam/idea.org", null, excluded = false))
        assertNull("blank ID", roam.nodeKey("org-roam/idea.org", " ", excluded = false))
        assertNull("conflict copy", roam.nodeKey("org-roam/idea.sync-conflict-20261201-120000-ABC.org", "abc", false))
        assertNull("inactive", orgRoam(null).nodeKey("org-roam/idea.org", "abc", false))
        assertEquals("a folder not on disk yet still keys its nodes", "abc", orgRoam("org-roam", exists = false).nodeKey("org-roam/idea.org", "abc", false))
    }

    // --- resolve ---

    @Test
    fun `resolve joins a folder-relative path onto the folder`() {
        assertEquals("org-roam/daily", roam.resolve("daily"))
        assertEquals("org-roam/daily", roam.resolve("/daily/"))
        assertEquals("org-roam", roam.resolve(""))
        assertEquals("daily", wholeVault.resolve("daily"))
        assertEquals("", wholeVault.resolve(""))
    }

    @Test
    fun `resolve never climbs out of the folder`() {
        assertEquals("org-roam", roam.resolve("../elsewhere"))
        assertEquals("org-roam/b", roam.resolve("a/../b"))
    }

    @Test
    fun `resolve keeps using a missing folder, and the vault root before one is picked`() {
        assertEquals("org-roam/daily", orgRoam("org-roam", exists = false).resolve("daily"))
        assertEquals("daily", orgRoam(null).resolve("daily"))
    }
}
