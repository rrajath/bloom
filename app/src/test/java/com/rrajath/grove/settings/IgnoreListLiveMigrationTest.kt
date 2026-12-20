package com.rrajath.grove.settings

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.JvmFileStore
import java.io.File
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The one-time step that drops `.orgzlyignore` lines an older Bloom copied into its own list. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class IgnoreListLiveMigrationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val prefs = IsolatedPreferencesDataStore()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val repo = SettingsRepository(ApplicationProvider.getApplicationContext(), scope, prefs.store)
    private val store: FileStore by lazy { JvmFileStore(tmp.root) }

    @After
    fun tearDown() {
        scope.cancel()
        prefs.close()
    }

    private fun after(lastWrite: (GroveSettings) -> Boolean) =
        runBlocking { withTimeout(5_000) { repo.settings.first(lastWrite) } }

    /** What the old import left: its copied lines merged after the user's own. */
    private suspend fun oldImport(list: String, importedFromFile: Boolean) {
        repo.setIgnoreList(list)
        repo.setIgnoreListImportedFromFile(importedFromFile)
        repo.markIgnoreListImportCheckDone()
    }

    @Test
    fun `an imported whitelist is removed and Bloom keeps only its own drafts line`() = runBlocking {
        // The old import dropped `!` lines, so a whitelist file left a bare `*` behind.
        File(tmp.root, ".orgzlyignore").writeText("*\n!todos.org\n")
        oldImport("drafts\n*", importedFromFile = true)

        IgnoreListLiveMigration.run(repo) { store }

        val s = after { it.ignoreListLiveMigrationDone }
        assertEquals("drafts", s.ignoreList)
        assertTrue(s.ignoreListMigrationNotePending)
        assertEquals("the file is never written", "*\n!todos.org\n", File(tmp.root, ".orgzlyignore").readText())
    }

    @Test
    fun `nothing imported leaves the list unchanged and never reads the vault`() = runBlocking {
        File(tmp.root, ".orgzlyignore").writeText("drafts\n")
        oldImport("drafts", importedFromFile = false)

        IgnoreListLiveMigration.run(repo) { error("the vault must not be read") }

        val s = after { it.ignoreListLiveMigrationDone }
        assertEquals("drafts", s.ignoreList)
        assertFalse(s.ignoreListMigrationNotePending)
    }

    @Test
    fun `the step runs once`() = runBlocking {
        File(tmp.root, ".orgzlyignore").writeText("archive\n")
        oldImport("archive", importedFromFile = true)
        IgnoreListLiveMigration.run(repo) { store }
        after { it.ignoreListLiveMigrationDone }

        // The user later types the same line into Bloom's list themselves.
        repo.setIgnoreList("archive")
        after { it.ignoreList == "archive" }
        IgnoreListLiveMigration.run(repo) { store }

        assertEquals("archive", repo.current().ignoreList)
    }

    @Test
    fun `no vault yet leaves the step pending for the next launch`() = runBlocking {
        oldImport("drafts\n*", importedFromFile = true)

        IgnoreListLiveMigration.run(repo) { null }

        val s = repo.current()
        assertFalse(s.ignoreListLiveMigrationDone)
        assertEquals("drafts\n*", s.ignoreList)
    }

    @Test
    fun `strip compares trimmed lines and keeps the rest in order`() {
        assertEquals(
            "drafts\n*.bak",
            IgnoreListLiveMigration.strip(" archive \ndrafts\n*\n*.bak", "# phone only\n*\narchive\n"),
        )
    }
}
