package com.rrajath.grove.ui.capture

import android.app.Application
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.RoomNoteIndex
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.sync.SyncEngine
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Capture editor link suggestions run only when the draft's file will be created
 * inside the linked notes folder, and offer only nodes, read through
 * [CaptureViewModel.autoLinkIndex] after the screen's [CaptureViewModel.loadAutoLinkIndex].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CaptureSuggestionScopeTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val vault = mapOf(
        "org-roam/entropy.org" to ":PROPERTIES:\n:ID: entropy-id\n:END:\n#+title: Entropy\n",
        "projects.org" to "* Entanglement\n:PROPERTIES:\n:ID: entanglement-id\n:END:\n",
    )
    private val store = FakeFileStore(vault)
    private val settings = FakeSettingsRepository(
        GroveSettings(
            vaultTreeUri = "content://vault/tree",
            linkedNotesSystem = LinkedNotesSystem.ORG_ROAM,
            orgRoamFolder = "org-roam",
            linkedNotesShowSuggestions = true,
        ),
    )
    private val scope = settings.settings.map { LinkedNotesScope.of(it, folderExists = { true }, attach = AttachConfig.Default) }
    private val templatesStore = IsolatedPreferencesDataStore()
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)

    private fun node(dir: String) = CaptureTemplate(
        "node", "Node", targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.ROAM_NODE, roamDirectory = dir, newFileTemplate = "#+title: %?",
    )

    @After
    fun tearDown() {
        db.close()
        templatesStore.close()
    }

    private suspend fun TestScope.indexAfterLoad(template: CaptureTemplate): List<String>? {
        val vm = CaptureViewModel(
            templatesRepository = TemplatesRepository(templatesStore.store),
            database = db,
            sync = FakeSyncTrigger(),
            vaultFlow = MutableStateFlow<Vault?>(Vault(store)),
            settings = settings,
            dispatchers = mainDispatcherRule.appDispatchers,
            linkedNotesScope = scope,
        )
        SyncEngine(store, RoomNoteIndex(db)) { 0L }.sync()
        vm.loadAutoLinkIndex(template)
        advanceUntilIdle()
        return vm.autoLinkIndex.value?.map { it.id }
    }

    @Test
    fun `a node template inside the folder offers only the folder's nodes`() = runTest {
        assertEquals(listOf("entropy-id"), indexAfterLoad(node("org-roam/refs")))
    }

    @Test
    fun `a node template writing outside the folder gets no suggestions`() = runTest {
        assertNull(indexAfterLoad(node("notes")))
    }
}
