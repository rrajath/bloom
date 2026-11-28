package com.rrajath.grove.settings

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Clocking settings persist through [SettingsRepository]'s injected DataStore. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ClockSettingsTest {

    private val store = IsolatedPreferencesDataStore()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val repo = SettingsRepository(ApplicationProvider.getApplicationContext(), scope, store.store)

    @After
    fun tearDown() {
        scope.cancel()
        store.close()
    }

    /** The settings flow can replay the previous value right after an edit; wait for the write. */
    private fun after(lastWrite: (GroveSettings) -> Boolean) =
        runBlocking { withTimeout(5_000) { repo.settings.first(lastWrite) } }

    @Test
    fun `defaults stop on done, drop zero clocks, notify, and switch no state`() {
        val s = runBlocking { repo.settings.first() }
        assertTrue(s.clockOutWhenDone)
        assertTrue(s.discardZeroClocks)
        assertTrue(s.clockNotification)
        assertNull(s.clockInState)
        assertNull(s.clockOutState)
        assertTrue(s.showClockOnNotebooks)
    }

    @Test
    fun `every clocking setter writes the injected store`() = runBlocking {
        repo.setClockOutWhenDone(false)
        repo.setDiscardZeroClocks(false)
        repo.setClockNotification(false)
        repo.setClockInState("NEXT")
        repo.setShowClockOnNotebooks(false)
        repo.setClockOutState("WAITING")
        val s = after { it.clockOutState != null }
        assertFalse(s.clockOutWhenDone)
        assertFalse(s.discardZeroClocks)
        assertFalse(s.clockNotification)
        assertEquals("NEXT", s.clockInState)
        assertEquals("WAITING", s.clockOutState)
        assertFalse(s.showClockOnNotebooks)
    }

    @Test
    fun `a null state clears the switch`() = runBlocking {
        repo.setClockInState("NEXT")
        after { it.clockInState == "NEXT" }
        repo.setClockInState(null)
        assertNull(after { it.clockInState == null }.clockInState)
    }
}
