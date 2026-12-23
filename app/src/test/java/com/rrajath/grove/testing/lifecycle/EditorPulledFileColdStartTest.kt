package com.rrajath.grove.testing.lifecycle

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.editor.EditorUiState
import com.rrajath.grove.ui.editor.EditorViewModel
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What an editor shows first when sync replaced its file while it was closed, or while it was opening. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class EditorPulledFileColdStartTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val old = "* Plan\nold\n"
    private val pulled = "* Plan\nold\nadded by the laptop\n"
    private val files = FakeFileStore(mapOf("n.org" to old))

    /** Runs once, right after the editor read the file and before it gets the text. */
    private var afterRead: (suspend () -> Unit)? = null
    private val store = object : FileStore by files {
        override suspend fun read(name: String) = files.read(name).also { afterRead?.also { afterRead = null }?.invoke() }
    }
    private val changedBySync = MutableSharedFlow<String>()
    private val db = InMemoryGroveDatabase.create(queryCoroutineContext = main.dispatcher)
    private val vm = EditorViewModel(
        vaultFlow = MutableStateFlow(Vault(store, parseDispatcher = main.dispatcher)),
        sync = FakeSyncTrigger(),
        database = db,
        settings = FakeSettingsRepository(GroveSettings(vaults = listOf(VaultConfig.webDav()), autoSaveNotes = false)),
        keywords = MutableStateFlow(OrgKeywords.DEFAULT),
        dispatchers = main.appDispatchers,
        templatesRepository = TemplatesRepository(ApplicationProvider.getApplicationContext<Application>()),
        changedBySync = changedBySync,
    )

    @After
    fun tearDown() {
        vm.viewModelScope.cancel()
        db.close()
    }

    @Test
    fun `a note pulled while the app was closed opens on the new text, with no banner or message`() = runTest {
        files.write("n.org", pulled)
        val shown = mutableListOf<EditorUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { shown += it } }

        assertTrue("loading until the file is read", shown.single().loading)
        vm.load(NoteRef("n.org", 0))
        advanceUntilIdle()

        val first = shown.first { !it.loading }
        assertTrue(first.buffer, "added by the laptop" in first.buffer)
        assertFalse(shown.any { it.staleFile || it.dirty })
        assertNull(vm.snack.value)
    }

    @Test
    fun `a pull that lands while the note opens is shown, and the next save keeps it`() = runTest {
        afterRead = {
            files.write("n.org", pulled)
            changedBySync.emit("n.org")
        }
        vm.load(NoteRef("n.org", 0))
        advanceUntilIdle()
        assertTrue(vm.state.value.buffer, "added by the laptop" in vm.state.value.buffer)

        vm.onBufferChange(vm.state.value.buffer.trimEnd() + "\ntyped")
        vm.save()
        advanceUntilIdle()
        assertEquals("* Plan\nold\nadded by the laptop\ntyped\n", files.read("n.org"))
    }
}
