package com.rrajath.grove.testing

import com.rrajath.grove.GroveApplication
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import kotlinx.coroutines.cancel

/**
 * A [GroveApplication] whose [onCreate] is a no-op, for Robolectric unit tests
 * that need the real application type (its `by lazy` singletons, `contentResolver`,
 * `getString`) but not its process-start side effects — the appScope collectors,
 * `SyncManager` wiring, WorkManager scheduling, reminder reconciliation.
 *
 * Robolectric makes one per test and calls [onTerminate] after it. Each has its own settings
 * store and stops its coroutines there, so neither reaches the next test in the same JVM.
 *
 * Used via `@Config(application = TestGroveApplication::class)`.
 */
class TestGroveApplication : GroveApplication() {
    private val settingsStore = lazy { IsolatedPreferencesDataStore() }

    override fun createSettingsRepository() = SettingsRepository(this, appScope, settingsStore.value.store)

    override fun onTerminate() {
        appScope.cancel()
        if (settingsStore.isInitialized()) settingsStore.value.close()
        super.onTerminate()
    }

    override fun onCreate() {
        // Deliberately does not call super.onCreate(): see class doc.
    }
}
