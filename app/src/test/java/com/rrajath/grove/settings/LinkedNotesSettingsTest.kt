package com.rrajath.grove.settings

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Settings § Linked Notes persists through [SettingsRepository]'s injected DataStore.
 * Assertions read the raw stored preferences, the source of truth, as well as the
 * [GroveSettings] the app sees.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class LinkedNotesSettingsTest {

    private val store = IsolatedPreferencesDataStore()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val repo = SettingsRepository(ApplicationProvider.getApplicationContext(), scope, store.store)

    private val systemKey = stringPreferencesKey("linked_notes_system")
    private val folderKey = stringPreferencesKey("org_roam_folder")
    private val dailiesKey = stringPreferencesKey("org_roam_dailies_directory")
    private val backlinksKey = booleanPreferencesKey("linked_notes_show_backlinks")
    private val suggestionsKey = booleanPreferencesKey("linked_notes_show_suggestions")
    private val wholeFileKey = booleanPreferencesKey("linked_notes_open_whole_file")

    @After
    fun tearDown() {
        scope.cancel()
        store.close()
    }

    /** The settings flow can replay the previous value right after an edit; wait for the write. */
    private fun after(lastWrite: (GroveSettings) -> Boolean) =
        runBlocking { withTimeout(5_000) { repo.settings.first(lastWrite) } }

    private fun stored(): Preferences = runBlocking { store.store.data.first() }

    @Test
    fun `a fresh store reads Off with no folder and nothing enabled`() {
        val s = runBlocking { repo.settings.first() }
        assertEquals(LinkedNotesSystem.OFF, s.linkedNotesSystem)
        assertNull(s.orgRoamFolder)
        assertNull(s.orgRoamDailiesDirectory)
        assertFalse(s.linkedNotesEnabled)
        assertFalse(s.linkedNotesBacklinksActive)
        assertFalse(s.linkedNotesSuggestionsActive)
        assertNull(stored()[systemKey])
        assertNull(stored()[folderKey])
    }

    @Test
    fun `every setter writes its snake_case key`() = runBlocking {
        repo.setLinkedNotesSystem(LinkedNotesSystem.ORG_ROAM)
        repo.setOrgRoamFolder("org-roam/")
        repo.setOrgRoamDailiesDirectory("daily")
        repo.setLinkedNotesShowBacklinks(true)
        repo.setLinkedNotesShowSuggestions(true)
        repo.setLinkedNotesOpenWholeFile(false)
        val s = after { !it.linkedNotesOpenWholeFile }
        val p = stored()
        assertEquals("org_roam", p[systemKey])
        assertEquals("org-roam", p[folderKey])
        assertEquals("daily", p[dailiesKey])
        assertEquals(true, p[backlinksKey])
        assertEquals(true, p[suggestionsKey])
        assertEquals(false, p[wholeFileKey])
        assertTrue(s.linkedNotesBacklinksActive)
    }

    @Test
    fun `Org-roam without a folder stays inactive until one is picked`() = runBlocking {
        repo.setLinkedNotesSystem(LinkedNotesSystem.ORG_ROAM)
        repo.setLinkedNotesShowBacklinks(true)
        val before = after { it.linkedNotesShowBacklinks }
        assertFalse(before.linkedNotesEnabled)
        assertFalse(before.linkedNotesBacklinksActive)
        repo.setOrgRoamFolder("")
        val after = after { it.orgRoamFolder != null }
        assertEquals("", stored()[folderKey])
        assertTrue(after.linkedNotesEnabled)
        assertTrue(after.linkedNotesBacklinksActive)
    }

    @Test
    fun `the Dailies location stores not set as an absent key, the folder root as empty, a subfolder as itself`() = runBlocking {
        repo.setOrgRoamDailiesDirectory("journals")
        assertEquals("journals", after { it.orgRoamDailiesDirectory == "journals" }.orgRoamDailiesDirectory)
        assertEquals("journals", stored()[dailiesKey])

        repo.setOrgRoamDailiesDirectory("")
        after { it.orgRoamDailiesDirectory == "" }
        assertEquals("", stored()[dailiesKey])

        repo.setOrgRoamDailiesDirectory(null)
        after { it.orgRoamDailiesDirectory == null }
        assertFalse(stored().contains(dailiesKey))
    }

    @Test
    fun `the first folder pick leaves the Dailies location not set`() = runBlocking {
        repo.setLinkedNotesSystem(LinkedNotesSystem.ORG_ROAM)
        repo.setOrgRoamFolder("custom")
        val s = after { it.orgRoamFolder == "custom" }
        assertNull(s.orgRoamDailiesDirectory)
        assertFalse(stored().contains(dailiesKey))
    }

    @Test
    fun `a confirmed folder change stores the folder and clears the Dailies location in one edit`() = runBlocking {
        repo.setOrgRoamFolder("org-roam")
        repo.setOrgRoamDailiesDirectory("daily")
        after { it.orgRoamDailiesDirectory == "daily" }
        // Every value the settings flow emits from here on: none may pair the new folder with the old location.
        val seen = java.util.Collections.synchronizedList(mutableListOf<GroveSettings>())
        val watcher = scope.launch { repo.settings.collect { seen += it } }
        repo.changeOrgRoamFolder("notes")
        after { it.orgRoamFolder == "notes" }
        watcher.cancel()
        assertEquals("notes", stored()[folderKey])
        assertFalse(stored().contains(dailiesKey))
        assertTrue(seen.none { it.orgRoamFolder == "notes" && it.orgRoamDailiesDirectory != null })
    }

    @Test
    fun `clearing the folder removes the stored key rather than storing Whole vault`() = runBlocking {
        repo.setOrgRoamFolder("org-roam")
        after { it.orgRoamFolder == "org-roam" }
        repo.setOrgRoamFolder(null)
        after { it.orgRoamFolder == null }
        assertFalse(stored().contains(folderKey))
    }

    @Test
    fun `importing an old export over a configured device turns Linked Notes off`() = runBlocking {
        repo.setLinkedNotesSystem(LinkedNotesSystem.ORG_ROAM)
        repo.setOrgRoamFolder("org-roam")
        after { it.orgRoamFolder == "org-roam" }
        val old = SettingsSerialization.import("""{"version": 23, "roamFeaturesEnabled": true}""")
        repo.applyImported(old)
        val s = after { it.orgRoamFolder == null }
        assertEquals(LinkedNotesSystem.OFF, s.linkedNotesSystem)
        assertEquals("off", stored()[systemKey])
        assertFalse(stored().contains(folderKey))
    }

    @Test
    fun `turning the system Off and back on keeps the folder, toggles and Dailies location`() = runBlocking {
        repo.setLinkedNotesSystem(LinkedNotesSystem.ORG_ROAM)
        repo.setOrgRoamFolder("org-roam")
        repo.setOrgRoamDailiesDirectory("daily")
        repo.setLinkedNotesShowBacklinks(true)
        repo.setLinkedNotesShowSuggestions(false)
        repo.setLinkedNotesOpenWholeFile(true)
        after { it.linkedNotesOpenWholeFile && it.orgRoamDailiesDirectory == "daily" }
        val before = stored()

        repo.setLinkedNotesSystem(LinkedNotesSystem.OFF)
        val off = after { it.linkedNotesSystem == LinkedNotesSystem.OFF }
        assertFalse(off.linkedNotesEnabled)
        assertEquals("off", stored()[systemKey])

        repo.setLinkedNotesSystem(LinkedNotesSystem.ORG_ROAM)
        val back = after { it.linkedNotesSystem == LinkedNotesSystem.ORG_ROAM }
        // Only the system key changed along the way; every other stored value is as it was.
        assertEquals(before.asMap(), stored().asMap())
        assertEquals("org-roam", back.orgRoamFolder)
        assertEquals("daily", back.orgRoamDailiesDirectory)
        assertTrue(back.linkedNotesEnabled)
        assertTrue(back.linkedNotesShowBacklinks)
        assertFalse(back.linkedNotesShowSuggestions)
        assertTrue(back.linkedNotesOpenWholeFile)
    }
}
