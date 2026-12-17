package com.rrajath.grove.ui.capture

import android.app.Application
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
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime

/**
 * Folders are created lazily (`openspec/changes/linked-notes-folder-scope`, task 9.7,
 * design §6): picking a linked notes folder or a subfolder that doesn't exist creates
 * nothing, and the first file written into it creates both. A node capture, a node
 * created from a selection and the first day file each go through [CaptureViewModel]
 * onto a real directory ([JvmFileStore]), and the test reads the bytes back from disk.
 * The SAF path is covered on a device (task 8.5).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class LazyLinkedNotesFolderCreationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var root: File
    private lateinit var vaultFlow: MutableStateFlow<Vault?>

    private val sync = FakeSyncTrigger()
    private val settings = FakeSettingsRepository(
        GroveSettings(
            vaultTreeUri = "content://vault/tree",
            linkedNotesSystem = LinkedNotesSystem.ORG_ROAM,
            orgRoamFolder = "custom",
            orgRoamDailiesDirectory = "journals",
        ),
    )
    // As the scope source reads a typed folder that isn't on disk: active, exists = false.
    private val scope = MutableStateFlow(LinkedNotesScope(LinkedNotesState.Active("custom", exists = false), attach = null))
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val templatesStore = IsolatedPreferencesDataStore()
    private val templatesRepository = TemplatesRepository(templatesStore.store) { emptyList() }

    private val now = LocalDateTime.of(2026, 12, 16, 9, 30)
    private val context = CaptureContext(now = now, id = "TEST-ID")

    private val journal = CaptureTemplate(
        id = "journal", name = "Journal", targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.DAILY, filenamePattern = "%<%Y-%m-%d>",
        newFileTemplate = "#+title: %date\n\n* %time %?",
    )

    private val reference = CaptureTemplate(
        id = "ref", name = "Reference", targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.ROAM_NODE, roamDirectory = "refs", filenamePattern = "%(slug)",
        newFileTemplate = ":PROPERTIES:\n:ID: %(id)\n:END:\n#+title: %?\n",
    )

    @Before
    fun setUp() {
        root = tmp.newFolder("vault")
        File(root, "inbox.org").writeText("* Inbox\n")
        vaultFlow = MutableStateFlow(Vault(JvmFileStore(root), parseDispatcher = mainDispatcherRule.dispatcher))
        assertFalse("the linked notes folder doesn't exist yet", File(root, "custom").exists())
    }

    @After
    fun tearDown() {
        db.close()
        templatesStore.close()
    }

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

    private suspend fun CaptureViewModel.liveTemplate(id: String): CaptureTemplate =
        templates.first { it.isNotEmpty() }.single { it.id == id }

    private fun draft(template: CaptureTemplate, typed: String): String {
        val full = PlaceholderExpander.expand(template.newFileTemplate, context)
        val (drawer, rest, cursor) = RoamFileId.splitDrawer(full.text, full.cursorOffset)
        return RoamFileId.joinDrawer(drawer, rest.substring(0, cursor) + typed + rest.substring(cursor))
    }

    private suspend fun TestScope.save(vm: CaptureViewModel, template: CaptureTemplate, path: String, text: String) {
        vm.saveRoam(path, text, context, template)
        advanceUntilIdle()
        assertEquals(SaveState.Saved(path), vm.saveState.value)
    }

    @Test
    fun `the first day file creates the linked notes folder and the Dailies folder`() = runTest {
        templatesRepository.save(listOf(journal))
        val vm = capture()
        val template = vm.liveTemplate("journal")
        val path = FilePerTargetPath.resolve(template, "", now)!!

        save(vm, template, path, draft(template, "Standup"))

        assertEquals("custom/journals/2026-12-16.org", path)
        assertTrue(File(root, "custom/journals").isDirectory)
        File(root, path).readText().let { assertTrue(it, it.contains("#+title: 2026-12-16") && it.contains("Standup")) }
    }

    @Test
    fun `a node capture creates the linked notes folder and the template's folder`() = runTest {
        templatesRepository.save(listOf(reference))
        val vm = capture()
        val template = vm.liveTemplate("ref")
        val text = draft(template, "Deep Work")
        val path = FilePerTargetPath.resolve(template, text, now)!!

        save(vm, template, path, text)

        assertEquals("custom/refs/deep_work.org", path)
        assertTrue(File(root, "custom/refs").isDirectory)
        val bytes = File(root, path).readText()
        assertTrue(bytes.contains(":ID: TEST-ID"))
        assertTrue(bytes.contains("#+title: Deep Work"))
    }

    @Test
    fun `a node created from a selection creates both folders`() = runTest {
        templatesRepository.save(listOf(reference))
        val vm = capture()
        val stored = templatesRepository.templates.first { it.isNotEmpty() }.single()

        val result = vm.createOrLinkRoamNode(stored, "Spaced repetition") as RoamNodeResult.Created

        assertEquals("custom/refs/spaced_repetition.org", result.path)
        assertTrue(File(root, "custom/refs").isDirectory)
        val bytes = File(root, result.path).readText()
        assertTrue(bytes.contains(":ID: NEW-ID"))
        assertTrue(bytes.contains("#+title: Spaced repetition"))
        assertEquals("the rest of the vault is untouched", "* Inbox\n", File(root, "inbox.org").readText())
    }
}
