package com.rrajath.grove.ui.capture

import android.app.Application
import com.rrajath.grove.capture.CaptureContext
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.FilePerTargetPath
import com.rrajath.grove.capture.PlaceholderExpander
import com.rrajath.grove.capture.RoamFileId
import com.rrajath.grove.capture.RoamHead
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
import java.time.LocalDateTime

/**
 * Dailies capture through [CaptureViewModel], asserted on the file bytes: the day file's
 * folder follows Settings, a new day gets the whole template, an existing day only the
 * entry, and the file `:ID:` drawer is never doubled. The template and draft are prepared
 * as CaptureEditorScreen prepares them (template from [CaptureViewModel.templates], path
 * from [FilePerTargetPath.resolve], drawer split and joined with [RoamFileId]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CaptureViewModelDailyIntegrationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val store = FakeFileStore(emptyMap())
    private val vaultFlow = MutableStateFlow<Vault?>(Vault(store, parseDispatcher = mainDispatcherRule.dispatcher))
    private val sync = FakeSyncTrigger()
    // Dailies location at the folder root: a Dailies capture with no location set writes nothing.
    private val settings = FakeSettingsRepository(GroveSettings(vaults = localVaults("content://vault/tree"), orgRoamDailiesDirectory = ""))
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val templatesStore = IsolatedPreferencesDataStore()
    private val templatesRepository = TemplatesRepository(templatesStore.store) { emptyList() }

    private val now = LocalDateTime.of(2026, 9, 6, 10, 0)
    private val context = CaptureContext(now = now, id = "TEST-ID")

    private fun journal(
        body: String = "#+title: %date\n\n* %time %?",
        location: TargetLocation = TargetLocation.BottomOfFile,
        emptyLinesBefore: Int = 0,
        emptyLinesAfter: Int = 0,
    ) = CaptureTemplate(
        id = "journal", name = "Journal", targetFile = "", location = location, template = "",
        kind = TemplateKind.DAILY,
        emptyLinesBefore = emptyLinesBefore,
        emptyLinesAfter = emptyLinesAfter,
        // Saved while the Dailies location was the vault root; must not pin the folder.
        roamDirectory = "",
        filenamePattern = "%<%Y-%m-%d>",
        newFileTemplate = body,
    )

    private fun capture() = CaptureViewModel(
        templatesRepository = templatesRepository,
        database = db,
        sync = sync,
        vaultFlow = vaultFlow,
        settings = settings,
        dispatchers = mainDispatcherRule.appDispatchers,
    )

    @After
    fun tearDown() {
        db.close()
        templatesStore.close()
    }

    /** The template as the capture editor gets it. */
    private suspend fun CaptureViewModel.liveTemplate(): CaptureTemplate = templates.first { it.isNotEmpty() }.single()

    /** What the editor's Save hands [CaptureViewModel.saveRoam] for a day file that doesn't exist yet. */
    private fun newDayDraft(template: CaptureTemplate, typed: String): String {
        val full = PlaceholderExpander.expand(template.newFileTemplate, context)
        val (drawer, rest, cursor) = RoamFileId.splitDrawer(full.text, full.cursorOffset)
        return RoamFileId.joinDrawer(drawer, rest.substring(0, cursor) + typed + rest.substring(cursor))
    }

    /** ... and for a day file that already exists: only the entry part. */
    private fun existingDayDraft(template: CaptureTemplate, typed: String): String =
        RoamHead.split(newDayDraft(template, typed)).second

    private suspend fun TestScope.save(vm: CaptureViewModel, path: String, draft: String, template: CaptureTemplate? = null) {
        vm.saveRoam(path, draft, context, template)
        advanceUntilIdle()
        assertEquals(SaveState.Saved(path), vm.saveState.value)
    }

    @Test
    fun `a Dailies capture writes into the current Dailies location`() = runTest {
        templatesRepository.save(listOf(journal()))
        settings.update { it.copy(orgRoamDailiesDirectory = "journal") }
        val vm = capture()
        val template = vm.liveTemplate()
        val path = FilePerTargetPath.resolve(template, "", now)!!

        save(vm, path, newDayDraft(template, "First"))

        assertEquals("journal/2026-09-06.org", path)
        assertEquals(":PROPERTIES:\n:ID: TEST-ID\n:END:\n#+title: 2026-09-06\n\n* 10:00 First", store.read(path))
    }

    @Test
    fun `the first capture of the day writes the whole template, the second only its entry`() = runTest {
        templatesRepository.save(listOf(journal()))
        settings.update { it.copy(orgRoamDailiesDirectory = "journal") }
        val vm = capture()
        val template = vm.liveTemplate()
        val path = FilePerTargetPath.resolve(template, "", now)!!
        save(vm, path, newDayDraft(template, "First"))

        val second = capture()
        save(second, path, existingDayDraft(template, "Second"))

        assertEquals(
            // The entry keeps the template's own blank line above it.
            ":PROPERTIES:\n:ID: TEST-ID\n:END:\n#+title: 2026-09-06\n\n* 10:00 First\n\n* 10:00 Second",
            store.read(path),
        )
    }

    @Test
    fun `a day file created between the existence check and Save gets only the entry`() = runTest {
        templatesRepository.save(listOf(journal()))
        val vm = capture()
        val template = vm.liveTemplate()
        val path = FilePerTargetPath.resolve(template, "", now)!!
        // The editor saw no file, so its draft is the whole template ...
        val draft = newDayDraft(template, "Mine")
        // ... then a sync brings the day in from another device.
        store.write(path, ":PROPERTIES:\n:ID: LAPTOP\n:END:\n#+title: 2026-09-06\n\n* 09:00 Laptop\n")

        save(vm, path, draft)

        assertEquals(
            ":PROPERTIES:\n:ID: LAPTOP\n:END:\n#+title: 2026-09-06\n\n* 09:00 Laptop\n\n* 10:00 Mine\n",
            store.read(path),
        )
    }

    @Test
    fun `a new day file gets exactly one ID drawer whether or not the header has one`() = runTest {
        val bodies = listOf(
            "#+title: %date\n\n* %time %?",
            ":PROPERTIES:\n:ID: %(id)\n:END:\n#+title: %date\n\n* %time %?",
            ":PROPERTIES:\n:ID: %(id)\n:ROAM_ALIASES: today\n:END:\n#+title: %date\n\n* %time %?",
        )
        for (body in bodies) {
            store.delete("2026-09-06.org")
            templatesRepository.save(listOf(journal(body)))
            val vm = capture()
            val template = vm.liveTemplate()
            val path = FilePerTargetPath.resolve(template, "", now)!!

            save(vm, path, newDayDraft(template, "Entry"))

            val text = store.read(path)
            assertEquals(body, 1, Regex("(?m)^:ID:").findAll(text).count())
            assertEquals(body, ":ID: TEST-ID", text.lines()[1])
            if ("ROAM_ALIASES" in body) assertEquals(":ROAM_ALIASES: today", text.lines()[2])
        }
    }

    @Test
    fun `a top-of-file Dailies template puts the entry above the day's first heading with its empty lines`() = runTest {
        templatesRepository.save(listOf(journal(location = TargetLocation.TopOfFile, emptyLinesAfter = 2)))
        val vm = capture()
        val template = vm.liveTemplate()
        val path = FilePerTargetPath.resolve(template, "", now)!!
        store.write(path, ":PROPERTIES:\n:ID: DAY\n:END:\n#+title: 2026-09-06\n\n* 09:00 First\n")

        save(vm, path, existingDayDraft(template, "Second"), template)

        assertEquals(
            ":PROPERTIES:\n:ID: DAY\n:END:\n#+title: 2026-09-06\n\n* 10:00 Second\n\n\n* 09:00 First\n",
            store.read(path),
        )
    }

    @Test
    fun `a bottom Dailies template with empty lines before sets the gap above the entry`() = runTest {
        templatesRepository.save(listOf(journal(emptyLinesBefore = 2)))
        val vm = capture()
        val template = vm.liveTemplate()
        val path = FilePerTargetPath.resolve(template, "", now)!!
        store.write(path, ":PROPERTIES:\n:ID: DAY\n:END:\n#+title: 2026-09-06\n\n* 09:00 First\n")

        save(vm, path, existingDayDraft(template, "Second"), template)

        assertEquals(
            ":PROPERTIES:\n:ID: DAY\n:END:\n#+title: 2026-09-06\n\n* 09:00 First\n\n\n* 10:00 Second\n",
            store.read(path),
        )
    }

    @Test
    fun `a top-of-file autosave is replaced in place on Save and keeps a line synced in between`() = runTest {
        templatesRepository.save(listOf(journal(location = TargetLocation.TopOfFile, emptyLinesBefore = 1, emptyLinesAfter = 1)))
        val vm = capture()
        val template = vm.liveTemplate()
        val path = FilePerTargetPath.resolve(template, "", now)!!
        store.write(path, ":PROPERTIES:\n:ID: DAY\n:END:\n#+title: 2026-09-06\n* 09:00 First\n")

        vm.autosaveRoam(path, existingDayDraft(template, "Dra"), context, template)
        advanceUntilIdle()
        // Another device adds to the bottom of the day while the editor is still open.
        store.write(path, store.read(path) + "* 09:30 Laptop\n")
        save(vm, path, existingDayDraft(template, "Draft done"), template)

        assertEquals(
            ":PROPERTIES:\n:ID: DAY\n:END:\n#+title: 2026-09-06\n\n* 10:00 Draft done\n\n* 09:00 First\n* 09:30 Laptop\n",
            store.read(path),
        )
    }
}
