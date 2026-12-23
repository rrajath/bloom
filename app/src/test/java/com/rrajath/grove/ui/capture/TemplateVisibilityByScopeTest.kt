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
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.ui.screens.settings.shownTemplateKinds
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
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Node and Dailies templates follow their gates (`linked-notes-folder-gate`, design §2):
 * no folder hides both, a folder without a Dailies location hides only Dailies, and a
 * folder not on disk yet keeps them. Org templates always stay. Each surface is read the
 * way the app reads it: the Capture Templates page through [shownTemplateKinds], the
 * picker through [CaptureViewModel.pickerTemplates] over the scope, and the share sheet
 * through [ShareTemplateRules.sheetTemplates], each fed [LinkedNotesFeatures.of].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class TemplateVisibilityByScopeTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val settings = FakeSettingsRepository(GroveSettings(vaults = localVaults("content://vault/tree")))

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
        settings.set(s.copy(vaults = localVaults("content://vault/tree")))
        folderOnDisk.value = onDisk
    }

    private suspend fun TestScope.pickerIds(): List<String> {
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
        // The templates come from DataStore, which emits on a real IO thread that
        // advanceUntilIdle() doesn't wait for: until it does, the picker holds its empty
        // initial value. Every case offers at least the org template, so wait for a list.
        return vm.pickerTemplates.first { it.isNotEmpty() }.map { it.id }
    }

    private suspend fun features() = LinkedNotesFeatures.of(scope.first(), settings.current)

    private suspend fun shareSheetIds(): List<String> =
        ShareTemplateRules.sheetTemplates(templatesRepository.templates.first(), features()).map { it.id }

    /** The templates the Capture Templates page lists: those in its shown sections. */
    private suspend fun pageIds(): List<String> {
        val kinds = shownTemplateKinds(features())
        return templatesRepository.templates.first().filter { it.kind in kinds }.map { it.id }
    }

    /** The invariant: the page, the picker and the share sheet offer the same templates. */
    private suspend fun TestScope.assertEverySurfaceOffers(ids: List<String>) {
        assertEquals("Capture Templates page", ids, pageIds())
        assertEquals("capture picker", ids, pickerIds())
        assertEquals("share sheet", ids, shareSheetIds())
    }

    private suspend fun TestScope.assertOnlyOrgTemplates() = assertEverySurfaceOffers(listOf("org"))

    @Test
    fun `a folder without a Dailies location offers node templates but no Dailies template on every surface`() = runTest {
        use(GroveSettings(orgRoamFolder = "org-roam", orgRoamDailiesDirectory = null))
        assertEverySurfaceOffers(listOf("org", "node"))
        // Hidden, not deleted.
        assertEquals(3, templatesRepository.templates.first().size)
    }

    @Test
    fun `no folder picked hides node and Dailies templates while org templates stay`() = runTest {
        use(GroveSettings(orgRoamFolder = null))
        assertOnlyOrgTemplates()
    }

    @Test
    fun `a folder not on disk yet still offers node and Dailies templates`() = runTest {
        use(GroveSettings(orgRoamFolder = "custom", orgRoamDailiesDirectory = "daily"), onDisk = false)
        assertEverySurfaceOffers(listOf("org", "node", "daily"))
    }

    @Test
    fun `an active folder offers every kind in section order`() = runTest {
        use(GroveSettings(orgRoamFolder = "org-roam", orgRoamDailiesDirectory = "daily"))
        assertEverySurfaceOffers(listOf("org", "node", "daily"))
    }
}
