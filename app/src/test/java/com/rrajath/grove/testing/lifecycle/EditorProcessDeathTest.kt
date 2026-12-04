package com.rrajath.grove.testing.lifecycle

import android.app.Application
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.editor.EditorViewModel
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * M5: the editor's unsaved buffer lives only in [EditorViewModel], so a process
 * killed in the background used to lose whatever the idle auto-save hadn't
 * written yet (all of it with Auto-save notes off). The view model now writes a
 * dirty buffer when the app's process lifecycle stops. "Process death" here is a
 * fresh view model over the same files, which is all that survives a kill.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class EditorProcessDeathTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val store = FakeFileStore(OrgFixtures.all)
    private val vaultFlow = MutableStateFlow<Vault?>(Vault(store, parseDispatcher = mainDispatcherRule.dispatcher))
    private val settings = FakeSettingsRepository().apply { update { it.copy(autoSaveNotes = false) } }
    private val db: GroveDatabase =
        InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val templatesRepository =
        TemplatesRepository(ApplicationProvider.getApplicationContext<Application>())

    /** Stands in for `ProcessLifecycleOwner`: RESUMED is "app in the foreground". */
    private class AppLifecycle : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
        fun background() { registry.currentState = Lifecycle.State.CREATED }
        fun foreground() { registry.currentState = Lifecycle.State.RESUMED }
    }

    private val app = AppLifecycle()
    private val viewModelStore = ViewModelStore()

    /** Built through a [ViewModelStore] so [ViewModelStore.clear] runs `onCleared`, as leaving the screen does. */
    private fun editor(lifecycle: Lifecycle? = app.lifecycle): EditorViewModel {
        val factory = viewModelFactory {
            initializer {
                EditorViewModel(
                    vaultFlow = vaultFlow,
                    sync = FakeSyncTrigger(),
                    database = db,
                    settings = settings,
                    keywords = MutableStateFlow(OrgKeywords.DEFAULT),
                    dispatchers = mainDispatcherRule.appDispatchers,
                    templatesRepository = templatesRepository,
                    appLifecycle = lifecycle,
                )
            }
        }
        return ViewModelProvider.create(viewModelStore, factory)[EditorViewModel::class]
    }

    private val shipRef = NoteRef(
        "projects.org",
        OrgParser.parse(OrgFixtures.all.getValue("projects.org")).headlines.first { it.title.startsWith("Ship v2") }.lineIndex,
    )

    private val edit = "\n*** TODO Typed just before the app was backgrounded"

    @After
    fun tearDown() {
        viewModelStore.clear()
        db.close()
    }

    @Test
    fun `backgrounding writes the dirty buffer with auto-save off, and a new process loads it`() = runTest {
        val vm = editor()
        vm.load(shipRef)
        advanceUntilIdle()
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + edit)
        advanceUntilIdle()
        assertFalse("auto-save is off: nothing written yet", store.read("projects.org").contains(edit.trim()))

        app.background()
        advanceUntilIdle()

        assertTrue(store.read("projects.org").contains(edit.trim()))
        assertFalse(vm.state.value.dirty)

        // The process dies; a new one opens the same note from disk.
        viewModelStore.clear()
        val revived = editor()
        revived.load(shipRef)
        advanceUntilIdle()
        assertTrue(revived.state.value.buffer.contains(edit.trim()))
    }

    @Test
    fun `discard after a background write puts the file back`() = runTest {
        val before = store.read("projects.org")
        val vm = editor()
        vm.load(shipRef)
        advanceUntilIdle()
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + edit)
        app.background()
        advanceUntilIdle()
        app.foreground()

        // The user comes back and edits once more, then leaves choosing Discard.
        vm.onBufferChange(vm.state.value.buffer + "more\n")
        var left = false
        vm.discardChanges { left = true }
        advanceUntilIdle()

        assertTrue(left)
        assertEquals(before, store.read("projects.org"))
    }

    /**
     * Known, not fixed (whitespace only, predates M5): an auto-save of a buffer
     * ending in a newline writes a trailing blank line into the subtree's span,
     * and Discard can't take it out again, because [com.rrajath.grove.org.OrgMutations.replaceSpan]
     * keeps a span's old trailing blank lines when the new text has fewer. The
     * idle auto-save does the same. Logged in internal/testing-overhaul/write-paths.md.
     */
    @Ignore("Discard leaves a trailing blank line an auto-save added; see write-paths.md")
    @Test
    fun `discard after a background write of a trailing newline puts the file back byte for byte`() = runTest {
        val before = store.read("projects.org")
        val vm = editor()
        vm.load(shipRef)
        advanceUntilIdle()
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + edit + "\n")
        app.background()
        advanceUntilIdle()

        vm.discardChanges { }
        advanceUntilIdle()

        assertEquals(before, store.read("projects.org"))
    }

    @Test
    fun `backgrounding with a clean buffer writes nothing`() = runTest {
        val vm = editor()
        vm.load(shipRef)
        advanceUntilIdle()
        val revision = store.revisionOf("projects.org")

        app.background()
        advanceUntilIdle()

        assertEquals(revision, store.revisionOf("projects.org"))
    }

    @Test
    fun `backgrounding never overwrites a file that changed on disk`() = runTest {
        val vm = editor()
        vm.load(shipRef)
        advanceUntilIdle()
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + edit)
        store.write("projects.org", store.read("projects.org") + "* Synced from the laptop\n")

        app.background()
        advanceUntilIdle()

        val disk = store.read("projects.org")
        assertTrue(disk.contains("* Synced from the laptop"))
        assertFalse(disk.contains(edit.trim()))
        assertTrue("the edit stays in memory, flagged stale", vm.state.value.dirty && vm.state.value.staleFile)
    }

    @Test
    fun `a cleared editor stops listening to the app lifecycle`() = runTest {
        val vm = editor()
        vm.load(shipRef)
        advanceUntilIdle()
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + edit)
        viewModelStore.clear()

        assertEquals(0, app.registry.observerCount)
    }
}
