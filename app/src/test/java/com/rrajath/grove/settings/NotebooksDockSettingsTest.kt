package com.rrajath.grove.settings

import android.app.Application
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Notebooks dock slot choices persist through [SettingsRepository]'s DataStore and its import path. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class NotebooksDockSettingsTest {

    private val store = IsolatedPreferencesDataStore()
    private val scopes = mutableListOf<CoroutineScope>()

    private fun newRepo(): SettingsRepository {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also(scopes::add)
        return SettingsRepository(ApplicationProvider.getApplicationContext(), scope, store.store)
    }

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
        store.close()
    }

    private fun SettingsRepository.awaitSettings(match: (GroveSettings) -> Boolean) =
        runBlocking { withTimeout(5_000) { settings.first(match) } }

    @Test
    fun `a store with no keys reads Search and New notebook`() {
        val s = runBlocking { newRepo().settings.first() }
        assertEquals(DockAction.SEARCH, s.notebooksDockLeft)
        assertEquals(DockAction.NEW_NOTEBOOK, s.notebooksDockRight)
    }

    @Test
    fun `written slots survive a fresh repository over the same store`() {
        val repo = newRepo()
        runBlocking {
            repo.setNotebooksDockLeft(DockAction.AGENDA)
            repo.setNotebooksDockRight(DockAction.LINKED_NOTES_LOOKUP)
        }
        repo.awaitSettings { it.notebooksDockRight == DockAction.LINKED_NOTES_LOOKUP }

        val fresh = newRepo().awaitSettings { true }
        assertEquals(DockAction.AGENDA, fresh.notebooksDockLeft)
        assertEquals(DockAction.LINKED_NOTES_LOOKUP, fresh.notebooksDockRight)
        // Stored as the stable storage key, not the enum name.
        val raw = runBlocking { store.store.data.first()[stringPreferencesKey("notebooks_dock_right")] }
        assertEquals("linked_notes_lookup", raw)
    }

    @Test
    fun `an unknown stored value reads as the slot default`() {
        runBlocking {
            store.store.updateData { prefs ->
                prefs.toMutablePreferences().apply { this[stringPreferencesKey("notebooks_dock_left")] = "warp" }
            }
        }
        assertEquals(DockAction.SEARCH, newRepo().awaitSettings { true }.notebooksDockLeft)
    }

    @Test
    fun `an imported file writes both slots to the store`() {
        val repo = newRepo()
        val imported = SettingsSerialization.import(
            SettingsSerialization.export(GroveSettings(notebooksDockLeft = DockAction.DAILIES, notebooksDockRight = DockAction.AGENDA)),
        )
        runBlocking { repo.applyImported(imported) }
        repo.awaitSettings { it.notebooksDockRight == DockAction.AGENDA }

        val fresh = newRepo().awaitSettings { true }
        assertEquals(DockAction.DAILIES, fresh.notebooksDockLeft)
        assertEquals(DockAction.AGENDA, fresh.notebooksDockRight)
    }
}
