package com.rrajath.grove.ui.dailies

import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.DefaultTemplates
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.dailies.DailiesConfig
import com.rrajath.grove.dailies.DailyNoteLookup
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.Vault
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

/**
 * The first Dailies capture template drives the Dailies screen (spec "First Dailies
 * template drives the Dailies screen" and "Empty day uses the chosen date"), wired as
 * the app wires it: [DailiesConfig.flow] over the settings and a real
 * [TemplatesRepository], into [DailiesViewModel] and [DailyNoteLookup].
 */
class DailiesConfigTest {

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    // On the test dispatcher, not IsolatedPreferencesDataStore's Dispatchers.IO, so
    // advanceUntilIdle also finishes the DataStore reads a refresh waits on.
    private val templatesScope = CoroutineScope(main.dispatcher + Job())
    private val templates by lazy {
        TemplatesRepository(
            PreferenceDataStoreFactory.create(scope = templatesScope) { File(tmp.root, "templates.preferences_pb") },
        ) { DefaultTemplates.all }
    }
    private val settings = FakeSettingsRepository(GroveSettings(orgRoamDailiesDirectory = "journal"))
    private val dec14 = LocalDate.of(2026, 12, 14)
    private val dec10 = LocalDate.of(2026, 12, 10)

    @After
    fun tearDown() = templatesScope.cancel()

    private fun daily(id: String, pattern: String, body: String = "#+title: %date\n\n* %time %?") = CaptureTemplate(
        id = id, name = id, targetFile = "", location = TargetLocation.BottomOfFile, template = "",
        kind = TemplateKind.DAILY, filenamePattern = pattern, newFileTemplate = body,
    )

    private val todo = CaptureTemplate(
        id = "todo", name = "TODO", targetFile = "tasks.org", location = TargetLocation.BottomOfFile, template = "* TODO %?",
    )

    private fun viewModel(store: FakeFileStore, ids: List<String> = listOf("ID-1", "ID-2")): DailiesViewModel {
        val vault = MutableStateFlow<Vault?>(Vault(store, parseDispatcher = main.dispatcher))
        val config = DailiesConfig.flow(settings.settings, templates.templates, MutableStateFlow(LinkedNotesScope.Off))
        val lookup = DailyNoteLookup(vault, config, CoroutineScope(main.dispatcher), main.dispatcher)
        return DailiesViewModel(vault, config, main.appDispatchers, lookup, orgIds = { n -> ids.take(n) })
    }

    private fun TestScope.open(vm: DailiesViewModel, date: LocalDate): DailiesNavState {
        vm.select(date)
        vm.refresh()
        advanceUntilIdle()
        return vm.state.value!!
    }

    @Test
    fun `the first Dailies template's pattern names the day's file`() = runTest(main.dispatcher) {
        templates.save(listOf(todo, daily("log", "%<%Y%m%d>"), daily("journal", "%<%Y-%m-%d>")))
        val vm = viewModel(FakeFileStore(mapOf("journal/20261214.org" to "#+title: today\n")))

        val nav = open(vm, dec14)

        assertEquals("journal/20261214.org", nav.fileName)
        assertTrue(nav.exists)
        assertEquals(setOf(dec14), nav.existingDates)
    }

    @Test
    fun `with no Dailies template the built-in pattern is used`() = runTest(main.dispatcher) {
        templates.save(listOf(todo))
        val vm = viewModel(FakeFileStore(mapOf("journal/2026-12-14.org" to "#+title: today\n")))

        val nav = open(vm, dec14)

        assertEquals("journal/2026-12-14.org", nav.fileName)
        assertTrue(nav.exists)
    }

    @Test
    fun `moving another Dailies template to the top changes the files the screen looks for`() = runTest(main.dispatcher) {
        templates.save(listOf(daily("journal", "%<%Y-%m-%d>"), todo, daily("log", "%<%Y%m%d>")))
        val vm = viewModel(FakeFileStore(mapOf("journal/2026-12-14.org" to "", "journal/20261210.org" to "")))
        assertEquals("journal/2026-12-14.org", open(vm, dec14).fileName)

        templates.move("log", -1)
        val nav = open(vm, dec14)

        assertEquals("journal/20261214.org", nav.fileName)
        assertEquals(setOf(dec10), nav.existingDates)
    }

    @Test
    fun `an empty past day starts from the header expanded for that day, with one file ID and a blank line`() = runTest(main.dispatcher) {
        templates.save(listOf(daily("journal", "%<%Y-%m-%d>")))
        val vm = viewModel(FakeFileStore(emptyMap()))
        val nav = open(vm, dec10)

        val start = vm.expandedHeaderFor(dec10)

        assertEquals("journal/2026-12-10.org", nav.fileName)
        // RR-331: a blank line under the head, then the cursor two lines under #+title.
        assertEquals(":PROPERTIES:\n:ID: ID-1\n:END:\n#+title: 2026-12-10\n\n", start.text)
        assertEquals(start.text.length, start.cursorOffset)
    }

    @Test
    fun `a header with the same ID drawer gets exactly one, other properties kept`() = runTest(main.dispatcher) {
        templates.save(
            listOf(
                daily(
                    "journal", "%<%Y-%m-%d>",
                    ":PROPERTIES:\n:ID: %(id)\n:ROAM_ALIASES: today\n:END:\n#+title: %date\n\n* %time %?",
                ),
            ),
        )
        val vm = viewModel(FakeFileStore(emptyMap()))
        open(vm, dec10)

        val start = vm.expandedHeaderFor(dec10)

        assertEquals(":PROPERTIES:\n:ID: ID-1\n:ROAM_ALIASES: today\n:END:\n#+title: 2026-12-10\n\n", start.text)
        assertEquals(1, Regex("(?m)^:ID:").findAll(start.text).count())
    }

    @Test
    fun `a header that already ends on a blank line gets no second one`() = runTest(main.dispatcher) {
        templates.save(listOf(daily("journal", "%<%Y-%m-%d>", "#+title: %date\n\n")))
        val vm = viewModel(FakeFileStore(emptyMap()))
        open(vm, dec10)

        val start = vm.expandedHeaderFor(dec10)

        assertTrue(start.text, start.text.endsWith("#+title: 2026-12-10\n\n"))
        assertEquals(start.text.length, start.cursorOffset)
    }
}
