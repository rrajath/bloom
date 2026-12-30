package com.rrajath.grove.settings

import android.app.Application
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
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
        assertEquals(ClockCardPlacement.BOTH, s.clockCardPlacement)
    }

    @Test
    fun `every clocking setter writes the injected store`() = runBlocking {
        repo.setClockOutWhenDone(false)
        repo.setDiscardZeroClocks(false)
        repo.setClockNotification(false)
        repo.setClockInState("NEXT")
        repo.setClockCardPlacement(ClockCardPlacement.NOTEBOOKS)
        repo.setClockOutState("WAITING")
        val s = after { it.clockOutState != null }
        assertFalse(s.clockOutWhenDone)
        assertFalse(s.discardZeroClocks)
        assertFalse(s.clockNotification)
        assertEquals("NEXT", s.clockInState)
        assertEquals("WAITING", s.clockOutState)
        assertEquals(ClockCardPlacement.NOTEBOOKS, s.clockCardPlacement)
    }

    @Test
    fun `the old Notebooks toggle migrates, on to Both and off to Sidebar`() = runBlocking {
        val legacy = booleanPreferencesKey("show_clock_on_notebooks")
        store.store.edit { it[legacy] = false }
        assertEquals(ClockCardPlacement.SIDEBAR, after { it.clockCardPlacement == ClockCardPlacement.SIDEBAR }.clockCardPlacement)
        store.store.edit { it[legacy] = true }
        assertEquals(ClockCardPlacement.BOTH, after { it.clockCardPlacement == ClockCardPlacement.BOTH }.clockCardPlacement)
    }

    @Test
    fun `a placement once chosen wins over the old toggle, which it clears`() = runBlocking {
        val legacy = booleanPreferencesKey("show_clock_on_notebooks")
        store.store.edit { it[legacy] = true }
        repo.setClockCardPlacement(ClockCardPlacement.NONE)
        assertEquals(ClockCardPlacement.NONE, after { it.clockCardPlacement == ClockCardPlacement.NONE }.clockCardPlacement)
        assertNull(store.store.data.first()[legacy])
    }

    @Test
    fun `a null state clears the switch`() = runBlocking {
        repo.setClockInState("NEXT")
        after { it.clockInState == "NEXT" }
        repo.setClockInState(null)
        assertNull(after { it.clockInState == null }.clockInState)
    }

    @Test
    fun `a heading path stored with cookies is read without them, keeping its levels`() = runBlocking {
        repo.setShareTarget("a.org", listOf("Work [1/2]", "Ship [%]"))
        assertEquals("Work/Ship", after { it.shareTargetHeadingPath.isNotEmpty() }.shareTargetHeadingPath)
    }
}
