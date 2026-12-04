package com.rrajath.grove.testing.lifecycle

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.vault.NotebooksUiState
import com.rrajath.grove.ui.vault.NotebooksViewModel
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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

/**
 * M5 cold start of the start screen. The vault opens after settings load (a
 * separate `stateIn(null)` chain in the app), and the Notebooks state used to
 * start at, and map a null vault to, `NoVault`: the "choose a folder" screen,
 * shown for a few frames on every cold start of a set-up app. A configured
 * folder whose vault isn't open yet is now `Loading`; the first `Loaded` state
 * already carries the pins.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class NotebooksColdStartTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val app = ApplicationProvider.getApplicationContext<TestGroveApplication>()
    private val store = FakeFileStore(OrgFixtures.all)
    private val db: GroveDatabase =
        InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val repoScope = CoroutineScope(mainDispatcherRule.dispatcher)
    private val settingsStore = IsolatedPreferencesDataStore()
    private val settings = SettingsRepository(app, repoScope, settingsStore.store)
    private val vaultFlow = MutableStateFlow<Vault?>(null)
    private val vms = mutableListOf<NotebooksViewModel>()

    private fun vm() = NotebooksViewModel(
        vaultFlow = vaultFlow,
        database = db,
        settingsRepository = settings,
        sync = FakeSyncTrigger(),
        dispatchers = mainDispatcherRule.appDispatchers,
    ).also { vms += it }

    /** Every distinct state the screen would render, sampled from its first composition on. */
    private val seen = mutableListOf<NotebooksUiState>()
    private var sampled: NotebooksViewModel? = null

    private fun TestScope.recordStates(vm: NotebooksViewModel): List<NotebooksUiState> {
        sampled = vm
        seen += vm.state.value
        // The screen's collectAsStateWithLifecycle: keeps the WhileSubscribed state live.
        backgroundScope.launch { vm.state.collect {} }
        return seen
    }

    private fun sample() {
        val now = sampled?.state?.value ?: return
        if (now != seen.last()) seen += now
    }

    private suspend fun TestScope.settle(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (true) {
            advanceUntilIdle()
            sample()
            if (condition()) return
            check(System.currentTimeMillis() < deadline) { "timed out: ${seen.map { it::class.simpleName }}" }
            @Suppress("BlockingMethodInNonBlockingContext")
            Thread.sleep(20)
        }
    }

    @After
    fun tearDown() {
        vms.forEach { it.viewModelScope.cancel() }
        repoScope.cancel()
        db.close()
        settingsStore.close()
    }

    @Test
    fun `a set-up app never shows the choose-folder state while its vault opens`() = runTest(mainDispatcherRule.dispatcher) {
        TestVaultSeeder.index(db, store)
        settings.setVaultTreeUri("content://grove-test-vault")
        settings.pinNotebook("projects.org")
        settings.settings.first { it.vaultTreeUri != null && it.pinnedItems.isNotEmpty() }

        val vm = vm()
        val states = recordStates(vm)
        // Settings and Room are ready; the vault is still opening.
        settle { true }
        repeat(5) { advanceUntilIdle(); sample() }
        vaultFlow.value = Vault(store, parseDispatcher = mainDispatcherRule.dispatcher)
        settle { states.last() is NotebooksUiState.Loaded }

        assertTrue("never NoVault: $states", states.none { it is NotebooksUiState.NoVault })
        val firstLoaded = states.first { it is NotebooksUiState.Loaded } as NotebooksUiState.Loaded
        assertEquals(listOf("projects.org"), firstLoaded.pinned.map { it.fileName })
    }

    @Test
    fun `an app with no folder chosen still shows the choose-folder state`() = runTest(mainDispatcherRule.dispatcher) {
        val vm = vm()
        val states = recordStates(vm)
        settle { states.last() is NotebooksUiState.NoVault }
    }
}
