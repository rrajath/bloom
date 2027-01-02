package com.rrajath.grove.ui.support

import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.data.FavoritesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.search.SearchRepository
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.testing.TestClockService
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.ui.agenda.AgendaViewModel
import com.rrajath.grove.ui.capture.CaptureViewModel
import com.rrajath.grove.ui.editor.EditorViewModel
import com.rrajath.grove.ui.search.SearchViewModel
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.vault.DocumentViewModel
import com.rrajath.grove.ui.vault.NotebooksViewModel
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.runBlocking

/**
 * Robolectric twin of `androidTest`'s `ScreenTestEnv`: wires real ViewModels
 * against `FakeFileStore`, an in-memory Room database, and per-test
 * [IsolatedPreferencesDataStore] instances so screen logic tests run on every
 * push without touching process-wide DataStore singletons.
 */
class RobolectricScreenTestEnv(
    vaultFiles: Map<String, String> = OrgFixtures.all,
    index: Boolean = true,
) {
    val app: GroveApplication = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val settingsStore = IsolatedPreferencesDataStore()
    private val favoritesStore = IsolatedPreferencesDataStore()
    private val templatesStore = IsolatedPreferencesDataStore()

    val store = FakeFileStore(vaultFiles)
    val vaultFlow = MutableStateFlow<Vault?>(Vault(store))
    val sync = FakeSyncTrigger()
    val keywords = MutableStateFlow(OrgKeywords.DEFAULT)
    val fakeSettings = FakeSettingsRepository(GroveSettings())
    val database: GroveDatabase = InMemoryGroveDatabase.create(app)

    val settingsRepository = SettingsRepository(app, scope, settingsStore.store)
    val searchRepository = SearchRepository(app)
    val favoritesRepository = FavoritesRepository(favoritesStore.store)
    val templatesRepository = TemplatesRepository(templatesStore.store)

    private val dispatchers = AppDispatchers()

    /** Whether the linked notes folder is on disk; false makes [linkedNotesScope] read Active with exists = false. */
    val linkedNotesFolderOnDisk = MutableStateFlow(true)

    /** The app's scope over [fakeSettings], as `LinkedNotesScopeSource` builds it after a sync pass. */
    val linkedNotesScope = combine(fakeSettings.settings, linkedNotesFolderOnDisk) { s, onDisk ->
        LinkedNotesScope.of(s, folderExists = { onDisk }, attach = AttachConfig.Default)
    }

    val clockService = TestClockService.create(vaultFlow, database, store, fakeSettings, scope)

    init {
        if (index) runBlocking { TestVaultSeeder.index(database, store) }
    }

    fun close() {
        // Stop and drain the scope's eager Room collectors (ClockService.running)
        // before the pool closes, or a query in flight throws "Connection pool is
        // closed" on an IO thread and fails whichever runTest is active.
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        database.close()
        settingsStore.close()
        favoritesStore.close()
        templatesStore.close()
    }

    fun searchViewModel(
        linkedNotesScope: StateFlow<LinkedNotesScope> = MutableStateFlow(LinkedNotesScope.Off),
    ) = SearchViewModel(
        vaultFlow = vaultFlow,
        sync = sync,
        searchRepository = searchRepository,
        database = database,
        keywordsFlow = keywords,
        settings = fakeSettings,
        dispatchers = dispatchers,
        linkedNotesScope = linkedNotesScope,
    )

    fun notebooksViewModel() = NotebooksViewModel(
        vaultFlow = vaultFlow,
        database = database,
        settingsRepository = settingsRepository,
        sync = sync,
        dispatchers = dispatchers,
    )

    fun documentViewModel() = DocumentViewModel(
        vaultFlow = vaultFlow,
        keywordsFlow = keywords,
        sync = sync,
        database = database,
        settingsRepository = settingsRepository,
        favoritesRepository = favoritesRepository,
        dispatchers = dispatchers,
        app = app,
        clockService = clockService,
    )

    fun editorViewModel() = EditorViewModel(
        vaultFlow = vaultFlow,
        sync = sync,
        database = database,
        settings = fakeSettings,
        keywords = keywords,
        dispatchers = dispatchers,
        templatesRepository = templatesRepository,
        linkedNotesScope = linkedNotesScope,
    )

    fun agendaViewModel(
        clock: () -> java.time.LocalDate = java.time.LocalDate::now,
        handle: androidx.lifecycle.SavedStateHandle = androidx.lifecycle.SavedStateHandle(),
    ) = AgendaViewModel(
        settingsRepository = settingsRepository,
        keywordsFlow = keywords,
        database = database,
        vaultFlow = vaultFlow,
        sync = sync,
        dispatchers = dispatchers,
        clockService = clockService,
        handle = handle,
        clock = clock,
    )

    fun templatesViewModel() = com.rrajath.grove.ui.capture.TemplatesViewModel(
        templatesRepository, database, vaultFlow, dispatchers,
    )

    fun captureViewModel() = CaptureViewModel(
        templatesRepository = templatesRepository,
        database = database,
        sync = sync,
        vaultFlow = vaultFlow,
        settings = fakeSettings,
        dispatchers = dispatchers,
        linkedNotesScope = linkedNotesScope,
    )
}

/** Set the screen under `GroveTheme`, matching production chrome. */
fun ComposeContentTestRule.setGroveContent(content: @Composable () -> Unit) {
    setContent { GroveTheme { content() } }
}

/**
 * Wall-clock wait for assertions that depend on real `Dispatchers.IO` /
 * `Dispatchers.Default` work under Robolectric. Compose's built-in `waitUntil`
 * advances frames and sleeps but never runs the main looper, so a `viewModelScope`
 * coroutine coming back from a background thread stays queued until the timeout,
 * unless the condition itself queries a node (which idles the looper).
 */
fun ComposeContentTestRule.waitUntilRealTime(
    timeoutMillis: Long = 5_000,
    condition: () -> Boolean,
) {
    val deadline = System.currentTimeMillis() + timeoutMillis
    while (!condition()) {
        check(System.currentTimeMillis() < deadline) {
            "Condition still not satisfied after ${timeoutMillis}ms (wall clock)"
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        mainClock.advanceTimeByFrame()
        Thread.sleep(10)
    }
}
