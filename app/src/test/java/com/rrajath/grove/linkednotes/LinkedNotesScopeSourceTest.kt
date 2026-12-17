package com.rrajath.grove.linkednotes

import android.app.Application
import com.rrajath.grove.attach.FixedAttachConfigSource
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.RoomNoteIndex
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.sync.SyncEngine
import com.rrajath.grove.sync.SyncResult
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.vault.JvmFileStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The scope provider over a real vault directory, a real sync and a real
 * index. A folder renamed or deleted outside Bloom reads
 * [LinkedNotesState.FolderMissing] after the next sync pass, with the stored
 * folder untouched. A folder that is there but holds no notes (a fresh
 * org-roam folder) is never missing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class LinkedNotesScopeSourceTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val db: GroveDatabase = InMemoryGroveDatabase.create()
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() {
        appScope.cancel()
        db.close()
    }

    private val root: File by lazy {
        tmp.newFolder("vault").also { v ->
            File(v, "org-roam").mkdirs()
            File(v, "org-roam/idea.org").writeText(":PROPERTIES:\n:ID: abc\n:END:\n#+title: Idea\n")
            File(v, "inbox.org").writeText("* Note\n")
        }
    }
    private val store by lazy { JvmFileStore(root) }
    private var clock = 0L

    /** A ticking clock, so each pass has its own [SyncResult] and the StateFlow publishes every one. */
    private val engine by lazy { SyncEngine(store, RoomNoteIndex(db)) { ++clock } }
    private val lastResult = MutableStateFlow<SyncResult?>(null)
    private val settings = FakeSettingsRepository(
        GroveSettings(linkedNotesSystem = LinkedNotesSystem.ORG_ROAM, orgRoamFolder = "org-roam")
    )

    private val source by lazy {
        LinkedNotesScopeSource(
            settings = settings,
            attachConfig = FixedAttachConfigSource(),
            syncPasses = lastResult,
            folderListed = { folder -> db.indexDao().anyNotebookUnderFlow("$folder/") },
            dirExists = { folder -> store.dirExists(folder) },
            appScope = appScope,
        )
    }

    /** One sync pass, published the way SyncManager publishes it. */
    private suspend fun sync() {
        lastResult.value = engine.sync()
    }

    /** Renames a vault folder the way another device or a file manager would. */
    private fun renameOutside(from: String, to: String) {
        assertTrue(File(root, from).renameTo(File(root, to)))
    }

    private suspend fun awaitState(expected: LinkedNotesState) {
        withTimeout(5_000) { source.scope.first { it.state == expected } }
    }

    @Test
    fun `before the first sync pass the picked folder reads active`() = runBlocking {
        awaitState(LinkedNotesState.Active("org-roam"))
    }

    @Test
    fun `a folder renamed outside Bloom reads missing after a sync, and the stored folder is unchanged`() = runBlocking {
        sync()
        awaitState(LinkedNotesState.Active("org-roam"))

        renameOutside("org-roam", "notes")
        sync()

        awaitState(LinkedNotesState.FolderMissing("org-roam"))
        assertEquals("org-roam", settings.current.orgRoamFolder)
        assertEquals(LinkedNotesSystem.ORG_ROAM, settings.current.linkedNotesSystem)
    }

    @Test
    fun `a folder deleted outside Bloom reads missing after a sync`() = runBlocking {
        sync()
        awaitState(LinkedNotesState.Active("org-roam"))

        assertTrue(File(root, "org-roam").deleteRecursively())
        sync()

        awaitState(LinkedNotesState.FolderMissing("org-roam"))
    }

    @Test
    fun `an empty folder made outside Bloom for new roam notes is active, not missing`() = runBlocking {
        settings.update { it.copy(orgRoamFolder = "roam-new") }
        sync()
        awaitState(LinkedNotesState.FolderMissing("roam-new"))

        // The user creates the folder in a file manager; nothing is in it yet.
        assertTrue(File(root, "roam-new").mkdirs())
        sync()

        awaitState(LinkedNotesState.Active("roam-new"))
    }

    @Test
    fun `an empty folder deleted outside Bloom reads missing on the next sync`() = runBlocking {
        settings.update { it.copy(orgRoamFolder = "roam-new") }
        sync()
        awaitState(LinkedNotesState.FolderMissing("roam-new"))
        assertTrue(File(root, "roam-new").mkdirs())
        sync()
        awaitState(LinkedNotesState.Active("roam-new"))

        // Nothing was ever indexed under it, so only the per-pass disk check can see it go.
        assertTrue(File(root, "roam-new").delete())
        sync()

        awaitState(LinkedNotesState.FolderMissing("roam-new"))
    }

    @Test
    fun `a folder whose notes were all deleted is active while the folder is there`() = runBlocking {
        renameOutside("org-roam", "elsewhere")
        sync()
        awaitState(LinkedNotesState.FolderMissing("org-roam"))

        // The folder comes back, but with no notes in it: the index has nothing under it.
        assertTrue(File(root, "org-roam").mkdirs())
        sync()

        awaitState(LinkedNotesState.Active("org-roam"))
    }

    @Test
    fun `re-picking the renamed folder makes the scope active on it`() = runBlocking {
        renameOutside("org-roam", "notes")
        sync()
        awaitState(LinkedNotesState.FolderMissing("org-roam"))

        settings.update { it.copy(orgRoamFolder = "notes") }

        awaitState(LinkedNotesState.Active("notes"))
    }

    @Test
    fun `the folder coming back on a later sync clears the missing state`() = runBlocking {
        renameOutside("org-roam", "notes")
        sync()
        awaitState(LinkedNotesState.FolderMissing("org-roam"))

        renameOutside("notes", "org-roam")
        sync()

        awaitState(LinkedNotesState.Active("org-roam"))
    }

    @Test
    fun `whole vault never reads missing`() = runBlocking {
        settings.update { it.copy(orgRoamFolder = "") }
        sync()
        awaitState(LinkedNotesState.Active(""))
    }

    @Test
    fun `a missing folder sharing a prefix with a real one still reads missing`() = runBlocking {
        settings.update { it.copy(orgRoamFolder = "org") }
        sync()
        awaitState(LinkedNotesState.FolderMissing("org"))
    }
}
