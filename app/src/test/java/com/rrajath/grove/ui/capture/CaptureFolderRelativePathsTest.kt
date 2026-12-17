package com.rrajath.grove.ui.capture

import android.app.Application
import com.rrajath.grove.R
import com.rrajath.grove.capture.CaptureContext
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.FilePerTargetPath
import com.rrajath.grove.capture.PlaceholderExpander
import com.rrajath.grove.capture.RoamFileId
import com.rrajath.grove.capture.RoamNodeResult
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.LinkedNotesState
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * Node and Dailies template folders are relative to the linked notes folder
 * (`openspec/changes/linked-notes-folder-scope`, task 7.1): a capture through
 * [CaptureViewModel] and a node created from a selection land under
 * `<folder>/<relative>/`, asserted on the files in the store. The path is
 * built as CaptureEditorScreen builds it: template from [CaptureViewModel.templates],
 * path from [FilePerTargetPath.resolve].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CaptureFolderRelativePathsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val store = FakeFileStore(emptyMap())
    private val vaultFlow = MutableStateFlow<Vault?>(Vault(store, parseDispatcher = mainDispatcherRule.dispatcher))
    private val sync = FakeSyncTrigger()
    private val settings = FakeSettingsRepository(
        GroveSettings(
            vaultTreeUri = "content://vault/tree",
            linkedNotesSystem = LinkedNotesSystem.ORG_ROAM,
            orgRoamFolder = "org-roam",
            orgRoamDailiesDirectory = "journal",
        ),
    )
    private val scope = MutableStateFlow(LinkedNotesScope(LinkedNotesState.Active("org-roam"), attach = null))
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val templatesStore = IsolatedPreferencesDataStore()
    private val templatesRepository = TemplatesRepository(templatesStore.store) { emptyList() }

    private val now = LocalDateTime.of(2026, 9, 6, 10, 0)
    private val context = CaptureContext(now = now, id = "TEST-ID")

    private val journal = CaptureTemplate(
        id = "journal", name = "Journal", targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.DAILY,
        // A stored folder never decides where a day file goes.
        roamDirectory = "elsewhere",
        filenamePattern = "%<%Y-%m-%d>",
        newFileTemplate = "#+title: %date\n\n* %time %?",
    )

    private val literature = CaptureTemplate(
        id = "lit", name = "Literature note", targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.ROAM_NODE,
        roamDirectory = "refs",
        filenamePattern = "%(slug)",
        newFileTemplate = ":PROPERTIES:\n:ID: %(id)\n:END:\n#+title: %?\n",
    )

    private fun capture() = CaptureViewModel(
        templatesRepository = templatesRepository,
        database = db,
        sync = sync,
        vaultFlow = vaultFlow,
        settings = settings,
        dispatchers = mainDispatcherRule.appDispatchers,
        orgIds = { "NEW-ID" },
        linkedNotesScope = scope,
    )

    @After
    fun tearDown() {
        db.close()
        templatesStore.close()
    }

    private suspend fun CaptureViewModel.liveTemplate(id: String): CaptureTemplate =
        templates.first { it.isNotEmpty() }.single { it.id == id }

    private fun draft(template: CaptureTemplate, typed: String): String {
        val full = PlaceholderExpander.expand(template.newFileTemplate, context)
        val (drawer, rest, cursor) = RoamFileId.splitDrawer(full.text, full.cursorOffset)
        return RoamFileId.joinDrawer(drawer, rest.substring(0, cursor) + typed + rest.substring(cursor))
    }

    private suspend fun TestScope.save(vm: CaptureViewModel, path: String, draft: String) {
        vm.saveRoam(path, draft, context)
        advanceUntilIdle()
        assertEquals(SaveState.Saved(path), vm.saveState.value)
    }

    @Test
    fun `a Dailies capture writes under the linked notes folder's Dailies location`() = runTest {
        templatesRepository.save(listOf(journal))
        val vm = capture()
        val template = vm.liveTemplate("journal")
        val path = FilePerTargetPath.resolve(template, "", now)!!

        save(vm, path, draft(template, "First"))

        assertEquals("org-roam/journal/2026-09-06.org", path)
        assertEquals(setOf("org-roam/journal/2026-09-06.org"), store.snapshot().keys)
        assertTrue(store.read(path).endsWith("* 10:00 First"))
    }

    @Test
    fun `a Dailies location of the folder root writes directly in the folder`() = runTest {
        settings.update { it.copy(orgRoamDailiesDirectory = "") }
        templatesRepository.save(listOf(journal))
        val vm = capture()
        val path = FilePerTargetPath.resolve(vm.liveTemplate("journal"), "", now)!!

        assertEquals("org-roam/2026-09-06.org", path)
    }

    @Test
    fun `a node capture writes under the linked notes folder and the template's folder`() = runTest {
        templatesRepository.save(listOf(literature))
        val vm = capture()
        val template = vm.liveTemplate("lit")
        val text = draft(template, "Deep Work")
        val path = FilePerTargetPath.resolve(template, text, now)!!

        save(vm, path, text)

        assertEquals("org-roam/refs/deep_work.org", path)
        assertEquals(setOf("org-roam/refs/deep_work.org"), store.snapshot().keys)
        assertTrue(store.read(path).contains("#+title: Deep Work"))
    }

    @Test
    fun `a node created from a selection lands under the linked notes folder`() = runTest {
        templatesRepository.save(listOf(literature))
        val vm = capture()
        // The chip offers templates as stored, folder relative to the linked notes folder.
        val stored = templatesRepository.templates.first { it.isNotEmpty() }.single()

        val result = vm.createOrLinkRoamNode(stored, "Spaced repetition") as RoamNodeResult.Created

        assertEquals("org-roam/refs/spaced_repetition.org", result.path)
        assertEquals(setOf("org-roam/refs/spaced_repetition.org"), store.snapshot().keys)
        assertTrue(store.read(result.path).contains(":ID: NEW-ID"))
        assertTrue(store.read(result.path).contains("#+title: Spaced repetition"))
    }

    @Test
    fun `a Dailies capture while the Dailies location is not set writes nothing`() = runTest {
        settings.update { it.copy(orgRoamDailiesDirectory = null) }
        templatesRepository.save(listOf(journal))
        val vm = capture()
        val template = vm.liveTemplate("journal")
        assertEquals(false, vm.dailiesLocationSet.first { !it })
        // The path the editor would compute; the save must refuse it anyway.
        val path = FilePerTargetPath.resolve(template, "", now)!!
        val text = draft(template, "First")

        vm.autosaveRoam(path, text, context, template)
        advanceUntilIdle()
        vm.saveRoam(path, text, context, template)
        advanceUntilIdle()

        assertEquals(SaveState.Failed(UiText.res(R.string.capture_dailies_location_not_set)), vm.saveState.value)
        assertEquals(emptySet<String>(), store.snapshot().keys)
    }
}
