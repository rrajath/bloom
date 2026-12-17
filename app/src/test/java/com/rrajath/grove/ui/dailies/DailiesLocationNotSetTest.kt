package com.rrajath.grove.ui.dailies

import com.rrajath.grove.dailies.DailiesConfig
import com.rrajath.grove.dailies.DailyNoteLookup
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.LinkedNotesState
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

/**
 * The Dailies screen while Settings › Linked Notes has no Dailies location
 * (`openspec/changes/linked-notes-folder-scope`, task 7.4, design §6a): the
 * screen's view model reports [DailiesViewModel.locationNotSet], publishes no
 * day, and nothing is written to the vault. The config is built the way the app
 * builds it, [DailiesConfig.flow] over settings, templates and the scope.
 */
class DailiesLocationNotSetTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val day = LocalDate.of(2026, 12, 16)
    private val scope = LinkedNotesScope(LinkedNotesState.Active("org-roam"), attach = null)
    private val settings = MutableStateFlow(
        GroveSettings(linkedNotesSystem = LinkedNotesSystem.ORG_ROAM, orgRoamFolder = "org-roam", orgRoamDailiesDirectory = null),
    )
    private val config = DailiesConfig.flow(settings, flowOf(emptyList()), flowOf(scope))
    private val store = FakeFileStore(mapOf("org-roam/idea.org" to "#+title: Idea\n"))
    private val vault = MutableStateFlow<Vault?>(Vault(store, parseDispatcher = main.dispatcher))
    private val lookup = DailyNoteLookup(vault, config, CoroutineScope(main.dispatcher), main.dispatcher)
    private val vm = DailiesViewModel(vault, config, main.appDispatchers, lookup)

    @Test
    fun `a not-set location resolves to no Dailies folder`() = runTest(main.dispatcher) {
        assertNull(config.first().directory)
        // The folder root is a set location, not the same as not set.
        settings.value = settings.value.copy(orgRoamDailiesDirectory = "")
        assertEquals("org-roam", config.first().directory)
    }

    @Test
    fun `opening Dailies with no location asks for one and writes nothing`() = runTest(main.dispatcher) {
        val before = store.snapshot()

        lookup.warm(day)
        vm.select(day)
        vm.refresh()
        advanceUntilIdle()

        assertTrue(vm.locationNotSet.value)
        assertNull(vm.state.value)
        assertNull(lookup.resolve(day))
        assertEquals("", vm.expandedHeaderFor(day).text)
        assertEquals("no day file or folder is created", before, store.snapshot())
    }

    @Test
    fun `picking a location afterwards opens the day on the next refresh`() = runTest(main.dispatcher) {
        vm.select(day)
        vm.refresh()
        advanceUntilIdle()
        assertTrue(vm.locationNotSet.value)

        settings.value = settings.value.copy(orgRoamDailiesDirectory = "daily")
        vm.refresh()
        advanceUntilIdle()

        assertFalse(vm.locationNotSet.value)
        assertEquals("org-roam/daily/2026-12-16.org", vm.state.value!!.fileName)
    }
}
