package com.rrajath.grove.ui.capture

import android.app.Application
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.ShareTemplateRules
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Node and Dailies templates follow the linked-notes scope (design §7): Off and no
 * folder each hide them from the capture picker and the share sheet, while org
 * templates stay; a folder not on disk yet keeps them. Each surface is read the way the app reads it: the
 * picker through [CaptureViewModel.pickerTemplates] over the scope, the share sheet
 * through [ShareTemplateRules.sheetTemplates] with [LinkedNotesFeatures.system].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class TemplateVisibilityByScopeTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val settings = FakeSettingsRepository(GroveSettings(vaultTreeUri = "content://vault/tree"))

    /** Whether the linked notes folder is on disk; false is a folder not created yet. */
    private val folderOnDisk = MutableStateFlow(true)

    /** The app's scope over [settings], as `LinkedNotesScopeSource` builds it after a sync pass. */
    private val scope = combine(settings.settings, folderOnDisk) { s, onDisk ->
        LinkedNotesScope.of(s, folderExists = { onDisk }, attach = AttachConfig.Default)
    }

    private val templatesStore = IsolatedPreferencesDataStore()
    private val templatesRepository = TemplatesRepository(templatesStore.store)
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)

    // Every template is share-capable, so the share sheet sees all three kinds.
    private val org = CaptureTemplate(
        "org", "Reading list", targetFile = "inbox.org", location = TargetLocation.BottomOfFile,
        template = "* [[%shared_url]]",
    )
    private val node = CaptureTemplate(
        "node", "Literature note", targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.ROAM_NODE, newFileTemplate = "#+title: %?\n%shared_url",
    )
    private val daily = CaptureTemplate(
        "daily", "Journal link", targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.DAILY, filenamePattern = "%<%Y-%m-%d>", newFileTemplate = "* %time [[%shared_url]] %?",
    )

    @After
    fun tearDown() {
        db.close()
        templatesStore.close()
    }

    private suspend fun use(s: GroveSettings, onDisk: Boolean = true) {
        templatesRepository.save(listOf(org, node, daily))
        settings.set(s.copy(vaultTreeUri = "content://vault/tree"))
        folderOnDisk.value = onDisk
    }

    private fun TestScope.pickerIds(): List<String> {
        val vm = CaptureViewModel(
            templatesRepository = templatesRepository,
            database = db,
            sync = FakeSyncTrigger(),
            vaultFlow = MutableStateFlow<Vault?>(Vault(FakeFileStore(emptyMap()))),
            settings = settings,
            dispatchers = mainDispatcherRule.appDispatchers,
            linkedNotesScope = scope,
        )
        backgroundScope.launch { vm.pickerTemplates.collect {} }
        advanceUntilIdle()
        return vm.pickerTemplates.value.map { it.id }
    }

    private suspend fun shareSheetIds(): List<String> {
        val system = LinkedNotesFeatures.of(scope.first(), settings.current).system
        return ShareTemplateRules.sheetTemplates(templatesRepository.templates.first(), system).map { it.id }
    }

    private suspend fun TestScope.assertOnlyOrgTemplates() {
        assertEquals(listOf("org"), pickerIds())
        assertEquals(listOf("org"), shareSheetIds())
    }

    @Test
    fun `Off hides node and Dailies templates while org templates stay`() = runTest {
        use(GroveSettings(linkedNotesSystem = LinkedNotesSystem.OFF, orgRoamFolder = "org-roam"))
        assertOnlyOrgTemplates()
    }

    @Test
    fun `no folder picked hides node and Dailies templates while org templates stay`() = runTest {
        use(GroveSettings(linkedNotesSystem = LinkedNotesSystem.ORG_ROAM, orgRoamFolder = null))
        assertOnlyOrgTemplates()
    }

    @Test
    fun `a folder not on disk yet still offers node and Dailies templates`() = runTest {
        use(GroveSettings(linkedNotesSystem = LinkedNotesSystem.ORG_ROAM, orgRoamFolder = "custom"), onDisk = false)
        val all = listOf("org", "node", "daily")
        assertEquals(all, pickerIds())
        assertEquals(all, shareSheetIds())
    }

    @Test
    fun `an active folder offers every kind in section order`() = runTest {
        use(GroveSettings(linkedNotesSystem = LinkedNotesSystem.ORG_ROAM, orgRoamFolder = "org-roam"))
        val all = listOf("org", "node", "daily")
        assertEquals(all, pickerIds())
        assertEquals(all, shareSheetIds())
    }
}
