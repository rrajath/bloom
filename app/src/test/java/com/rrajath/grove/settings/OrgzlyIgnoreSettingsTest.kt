package com.rrajath.grove.settings

import android.app.Application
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The device-local `.orgzlyignore` cache and live-migration flags persist through
 * [SettingsRepository], and Settings export carries only Bloom's own ignore lines.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class OrgzlyIgnoreSettingsTest {

    private val store = IsolatedPreferencesDataStore()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val repo = SettingsRepository(ApplicationProvider.getApplicationContext(), scope, store.store)

    @After
    fun tearDown() {
        scope.cancel()
        store.close()
    }

    /** The settings value carrying the last write (the shared flow can replay the one before). */
    private fun after(lastWrite: (GroveSettings) -> Boolean) =
        runBlocking { withTimeout(5_000) { repo.settings.first(lastWrite) } }

    @Test
    fun `defaults mean never read and migration not run`() = runBlocking {
        val s = repo.settings.first()
        assertNull(s.orgzlyIgnoreText)
        assertNull(s.orgzlyIgnoreReadAt)
        assertFalse(s.ignoreListLiveMigrationDone)
        assertFalse(s.ignoreListMigrationNotePending)
    }

    @Test
    fun `cached text and read time round-trip, and an absent file clears the text`() = runBlocking {
        repo.setOrgzlyIgnoreCache("*\n!todos.org\n", readAt = 1_000L)
        val present = after { it.orgzlyIgnoreReadAt == 1_000L }
        assertEquals("*\n!todos.org\n", present.orgzlyIgnoreText)

        repo.setOrgzlyIgnoreCache(null, readAt = 2_000L)
        val absent = after { it.orgzlyIgnoreReadAt == 2_000L }
        assertNull(absent.orgzlyIgnoreText)
    }

    @Test
    fun `an empty file is cached as empty text, not as absent`() = runBlocking {
        repo.setOrgzlyIgnoreCache("", readAt = 3_000L)
        assertEquals("", after { it.orgzlyIgnoreReadAt == 3_000L }.orgzlyIgnoreText)
    }

    @Test
    fun `completing the migration stores the list, raises the note and marks it done in one edit`() = runBlocking {
        repo.setIgnoreList("*\ndrafts")
        repo.completeIgnoreListLiveMigration(ignoreList = "drafts", showNote = true)
        val s = after { it.ignoreListLiveMigrationDone }
        assertEquals("drafts", s.ignoreList)
        assertTrue(s.ignoreListMigrationNotePending)

        repo.clearIgnoreListMigrationNote()
        assertFalse(after { !it.ignoreListMigrationNotePending }.ignoreListMigrationNotePending)
    }

    @Test
    fun `export writes Bloom's ignore lines and none of the orgzlyignore cache`() = runBlocking {
        repo.setIgnoreList("drafts")
        repo.setOrgzlyIgnoreCache("*\n!todos.org\n", readAt = 4_000L)
        val s = after { it.orgzlyIgnoreReadAt == 4_000L && it.ignoreList == "drafts" }

        val json = SettingsSerialization.export(s)

        assertTrue(json.contains("\"ignoreList\": \"drafts\""))
        assertFalse("`.orgzlyignore` text leaked into the export", json.contains("todos.org"))
        assertFalse(json.contains("orgzlyIgnore"))
        assertFalse(json.contains("ignoreListLiveMigrationDone"))
        // And an import never brings any of it back.
        assertNull(SettingsSerialization.import(json).orgzlyIgnoreText)
    }
}
