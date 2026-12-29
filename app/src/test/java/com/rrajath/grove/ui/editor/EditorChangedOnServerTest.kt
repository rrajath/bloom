package com.rrajath.grove.ui.editor

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.sync.ConflictResolution
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.ui.vault.computeUnifiedDiff
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An open note whose file sync replaces with the server's version. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class EditorChangedOnServerTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val file = "#+TITLE: Work\n\n* First\none\n* Second\ntwo\n* Third\nthree\n"
    private val store = FakeFileStore(mapOf("work.org" to file))
    private val settings = FakeSettingsRepository(GroveSettings(vaults = listOf(VaultConfig.webDav()), autoSaveNotes = false))
    private val changedBySync = MutableSharedFlow<String>()
    private val db = InMemoryGroveDatabase.create(queryCoroutineContext = main.dispatcher)
    private val vm = EditorViewModel(
        vaultFlow = MutableStateFlow(Vault(store, parseDispatcher = main.dispatcher)),
        sync = FakeSyncTrigger(),
        database = db,
        settings = settings,
        keywords = MutableStateFlow(OrgKeywords.DEFAULT),
        dispatchers = main.appDispatchers,
        templatesRepository = TemplatesRepository(ApplicationProvider.getApplicationContext<Application>()),
        changedBySync = changedBySync,
    )
    private val state get() = vm.state.value

    @After
    fun tearDown() {
        vm.viewModelScope.cancel()
        db.close()
    }

    private fun TestScope.open(title: String) {
        vm.load(NoteRef("work.org", OrgParser.parse(file).findByTitle(title)!!.lineIndex))
        advanceUntilIdle()
    }

    /** What a sync pass does to an open file. */
    private suspend fun TestScope.pull(text: String) {
        store.write("work.org", text)
        changedBySync.emit("work.org")
        advanceUntilIdle()
    }

    private suspend fun TestScope.resolve(resolution: ConflictResolution) {
        vm.compareStale()
        advanceUntilIdle()
        vm.resolveStale(resolution)
        advanceUntilIdle()
    }

    // --- Nothing unsaved ---

    @Test
    fun `a clean note takes the new text, wherever it moved, and says so`() = runTest {
        open("Second")
        val shown = state.bufferRevision

        pull(file.replace("* First\n", "* New on top\n* First\n").replace("two", "two, from the laptop"))

        assertTrue(state.buffer, state.buffer.startsWith("* Second\ntwo, from the laptop"))
        assertTrue("the field re-seeds on this", state.bufferRevision > shown)
        assertFalse(state.dirty || state.staleFile)
        assertEquals(UiText.res(R.string.editor_updated_from_server), vm.snack.value?.message)

        // The next save goes to the note's new place and touches nothing else.
        vm.onBufferChange(state.buffer.replace("laptop", "phone"))
        vm.save()
        advanceUntilIdle()
        assertEquals(
            "#+TITLE: Work\n\n* New on top\n* First\none\n* Second\ntwo, from the phone\n* Third\nthree\n",
            store.read("work.org"),
        )
    }

    @Test
    fun `a change elsewhere in the file leaves a clean note as it is, without a message`() = runTest {
        open("Second")
        pull(file.replace("one", "one, from the laptop"))

        assertNull(vm.snack.value)
        assertFalse(state.staleFile)
        vm.onBufferChange(state.buffer.replace("two", "2"))
        vm.save()
        advanceUntilIdle()
        assertEquals(file.replace("one", "one, from the laptop").replace("two", "2"), store.read("work.org"))
    }

    @Test
    fun `a clean note deleted on the server closes with an error instead of showing a neighbour`() = runTest {
        open("Second")
        pull(file.replace("* Second\ntwo\n", ""))
        assertEquals(UiText.res(R.string.editor_error_note_gone), state.error)
    }

    @Test
    fun `a clean whole-file editor follows too`() = runTest {
        vm.loadRegion("work.org", null, EditRegion.WHOLE_FILE)
        advanceUntilIdle()
        pull(file + "* Fourth\n")
        assertEquals(file + "* Fourth\n", state.buffer)
    }

    @Test
    fun `typing after an unchanged neighbour note was pulled is not interrupted`() = runTest {
        open("Second")
        vm.onBufferChange("* Second\ntyped")
        changedBySync.emit("other.org")
        advanceUntilIdle()
        assertFalse(state.staleFile)
    }

    // --- Unsaved edits ---

    @Test
    fun `unsaved edits stay and the banner offers to compare`() = runTest {
        open("Second")
        vm.onBufferChange("* Second\ntyped")
        val pulled = file.replace("two", "two, from the laptop")
        pull(pulled)

        assertTrue(state.staleFile && state.comparesStale)
        assertEquals("* Second\ntyped", state.buffer)
        vm.save()
        advanceUntilIdle()
        assertEquals("a save must not replace what the user hasn't seen", pulled, store.read("work.org"))
    }

    @Test
    fun `changing the keyword doesn't save over the server's text`() = runTest {
        open("Second")
        vm.onBufferChange("* Second\ntyped")
        val pulled = file.replace("two", "two, from the laptop")
        pull(pulled)
        vm.changeKeyword("DONE") // Marking done writes the file at once.
        advanceUntilIdle()
        assertEquals(pulled, store.read("work.org"))
        assertEquals("* Second\ntyped", state.buffer)
    }

    @Test
    fun `reload drops the edits for the server's text`() = runTest {
        open("Second")
        vm.onBufferChange("* Second\ntyped")
        pull(file.replace("two", "two, from the laptop"))
        vm.reloadFromServer()
        advanceUntilIdle()
        assertTrue(state.buffer.startsWith("* Second\ntwo, from the laptop"))
        assertFalse(state.dirty || state.staleFile)
    }

    @Test
    fun `comparing shows the edits in the server's file and keeping them writes just that`() = runTest {
        open("Second")
        vm.onBufferChange("* Second\ntyped")
        val pulled = "* On top\n" + file.replace("one", "one, from the laptop").replace("two", "two, from the laptop")
        pull(pulled)

        vm.compareStale()
        advanceUntilIdle()
        val mine = pulled.replace("two, from the laptop", "typed")
        assertEquals(mine, state.compare?.mine)
        assertEquals(pulled, state.compare?.theirs)
        assertEquals(computeUnifiedDiff(mine, pulled), state.compare?.diff)

        vm.resolveStale(ConflictResolution.KEEP_CURRENT)
        advanceUntilIdle()
        assertEquals(mine, store.read("work.org"))
        assertTrue(state.buffer, state.buffer.startsWith("* Second\ntyped"))
        assertFalse(state.dirty || state.staleFile)
        assertNull(state.compare)
    }

    @Test
    fun `keeping the server's version writes nothing`() = runTest {
        open("Second")
        vm.onBufferChange("* Second\ntyped")
        val pulled = file.replace("two", "two, from the laptop")
        pull(pulled)
        val revision = store.stat("work.org")
        resolve(ConflictResolution.KEEP_CONFLICT_COPY)
        assertEquals(revision, store.stat("work.org"))
        assertTrue(state.buffer.startsWith("* Second\ntwo, from the laptop"))
        assertFalse(state.dirty)
    }

    @Test
    fun `keeping both leaves both texts in the file and in the open note`() = runTest {
        open("Second")
        vm.onBufferChange("* Second\ntyped")
        pull(file.replace("two", "two, from the laptop"))
        resolve(ConflictResolution.KEEP_BOTH)
        val saved = store.read("work.org")
        for (text in listOf("typed", "two, from the laptop", "one", "three")) assertTrue(saved, text in saved)
        assertTrue(state.buffer, "typed" in state.buffer)
        assertFalse(state.dirty || state.staleFile)

        // What the editor now owns is exactly what it shows: saving it back changes nothing.
        vm.onBufferChange(state.buffer + " ")
        vm.onBufferChange(state.buffer.dropLast(1))
        vm.save()
        advanceUntilIdle()
        assertEquals(saved, store.read("work.org"))
    }

    @Test
    fun `a choice made on an outdated comparison writes nothing and shows the new one`() = runTest {
        open("Second")
        vm.onBufferChange("* Second\ntyped")
        pull(file.replace("two", "two, from the laptop"))
        vm.compareStale()
        advanceUntilIdle()
        val newer = file.replace("two", "two, changed yet again")
        store.write("work.org", newer)

        vm.resolveStale(ConflictResolution.KEEP_CURRENT)
        advanceUntilIdle()

        assertEquals(newer, store.read("work.org"))
        assertEquals(newer, state.compare?.theirs)
        assertEquals("* Second\ntyped", state.buffer)
    }

    @Test
    fun `edits to a note deleted on the server can still be kept`() = runTest {
        open("Second")
        vm.onBufferChange("* Second\ntyped")
        val pulled = file.replace("* Second\ntwo\n", "")
        pull(pulled)
        assertEquals("* Second\ntyped", state.buffer)
        resolve(ConflictResolution.KEEP_CURRENT)
        assertEquals(pulled + "* Second\ntyped\n", store.read("work.org"))
        assertTrue(state.buffer, state.buffer.startsWith("* Second\ntyped"))
    }

    @Test
    fun `edits to a file deleted on the server can still be kept`() = runTest {
        open("Second")
        vm.onBufferChange("* Second\ntyped")
        store.delete("work.org")
        changedBySync.emit("work.org")
        advanceUntilIdle()
        vm.compareStale()
        advanceUntilIdle()
        assertEquals("", state.compare?.theirs)
        vm.resolveStale(ConflictResolution.KEEP_CURRENT)
        advanceUntilIdle()
        assertEquals("* Second\ntyped", store.read("work.org"))
        assertNull(state.error)
        assertNotNull(state.loadedRevision)
    }

    // --- A local vault is as before ---

    @Test
    fun `a local vault still offers to overwrite`() = runTest {
        settings.update { it.copy(vaults = listOf(VaultConfig.local("content://tree/x"))) }
        open("Second")
        vm.onBufferChange("* Second\ntyped")
        pull(file.replace("one", "one, from Syncthing"))
        assertFalse(state.staleFile)
        vm.save()
        advanceUntilIdle()
        assertTrue(state.staleFile)
        assertFalse(state.comparesStale)
    }
}
