package com.rrajath.grove.clock

import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.clockedMinutes
import com.rrajath.grove.org.runningClock
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.TestClockService
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.Vault
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * The notification and widget actions ([ClockActionReceiver.perform]) on a cold
 * start: a [ClockService] that never saw the clock start, so the clock is found
 * from the intent's [ClockId] in its file, and the NotFound toast for a clock
 * that was closed elsewhere first.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class ClockActionReceiverTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val keywords = OrgKeywords.parse("TODO NEXT | DONE")
    private val store = FakeFileStore(mapOf("home.org" to "* TODO Gamma\nBody.\n"))
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val settings = FakeSettingsRepository(GroveSettings())
    private val scope = CoroutineScope(mainDispatcherRule.dispatcher)
    private var now = LocalDateTime.parse("2026-10-30T09:00")

    private fun vault() = Vault(store, keywords, parseDispatcher = mainDispatcherRule.dispatcher)
    private fun service(vault: MutableStateFlow<Vault?>) =
        TestClockService.create(vault, db, store, settings, scope, keywords, now = { now })

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private suspend fun gamma() = OrgParser.parse(store.read("home.org"), keywords).let { it to it.headlines[0] }

    /** Clock in on Gamma through one service, and return the notification's intent for [action]. */
    private suspend fun TestScope.runningIntent(action: String): Intent {
        TestVaultSeeder.index(db, store, keywords)
        advanceUntilIdle()
        val warm = service(MutableStateFlow(vault()))
        assertTrue(warm.clockIn("home.org", 0, switchConfirmed = true) is ClockResult.Done)
        advanceUntilIdle()
        return ClockActionReceiver.intent(context, action, warm.running.value.single())
    }

    @Test
    fun `the intent carries the clock's file and start, and the line only as a hint`() = runTest {
        val intent = runningIntent(ClockActionReceiver.ACTION_CLOCK_OUT)
        assertEquals(ClockId("home.org", LocalDateTime.parse("2026-10-30T09:00")), ClockActionReceiver.clockFrom(intent))
        assertNull("no start, no clock", ClockActionReceiver.clockFrom(Intent(ClockActionReceiver.ACTION_CLOCK_OUT)))
    }

    @Test
    fun `clock out on a cold start closes the clock found by its id`() = runTest {
        val intent = runningIntent(ClockActionReceiver.ACTION_CLOCK_OUT)
        now = LocalDateTime.parse("2026-10-30T09:40")

        val cold = service(MutableStateFlow(vault()))
        assertTrue("the cold service has collected nothing", cold.running.value.isEmpty())
        assertNull("no toast", ClockActionReceiver.perform(cold, intent))

        val (doc, h) = gamma()
        assertNull(doc.runningClock(h))
        assertEquals(40, doc.clockedMinutes(h))
    }

    @Test
    fun `an action that arrives before the vault is up waits for it`() = runTest {
        val intent = runningIntent(ClockActionReceiver.ACTION_CANCEL)
        val vault = MutableStateFlow<Vault?>(null)
        val cold = service(vault)

        val toast = async { ClockActionReceiver.perform(cold, intent) }
        advanceTimeBy(1_000)
        assertFalse("still waiting on the vault", toast.isCompleted)
        vault.value = vault()

        assertNull(toast.await())
        val (doc, h) = gamma()
        assertNull("canceled", doc.runningClock(h))
        assertFalse("nothing logged, the emptied LOGBOOK is gone", store.read("home.org").contains(":LOGBOOK:"))
    }

    @Test
    fun `a clock closed elsewhere first toasts that it was already stopped and writes nothing`() = runTest {
        val intent = runningIntent(ClockActionReceiver.ACTION_CLOCK_OUT)
        store.write("home.org", "* TODO Gamma\nBody.\n")
        val before = store.read("home.org")

        val toast = ClockActionReceiver.perform(service(MutableStateFlow(vault())), intent)

        assertEquals(R.string.clock_toast_already_stopped, toast)
        assertEquals(before, store.read("home.org"))
    }

    @Test
    fun `an unknown action does nothing`() = runTest {
        val intent = runningIntent(ClockActionReceiver.ACTION_CLOCK_OUT).setAction("something.else")
        val before = store.read("home.org")

        assertNull(ClockActionReceiver.perform(service(MutableStateFlow(vault())), intent))
        assertEquals(before, store.read("home.org"))
        val (doc, h) = gamma()
        assertNotNull(doc.runningClock(h))
    }
}
