package com.rrajath.grove.testing.race

import com.rrajath.grove.data.ReminderEntity
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.PlanningDates
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.testing.support.GatedFileStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.testing.support.assertWaitsForVaultLock
import com.rrajath.grove.testing.support.raceWrites
import com.rrajath.grove.ui.reminders.reschedulePlanningInFile
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.widget.QuickAddTarget
import com.rrajath.grove.widget.markLedgerRowDone
import com.rrajath.grove.widget.quickAddToFile
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Lock, race and external-change tests for the two vault writers that live in
 * activities: the reminder Reschedule sheet ([reschedulePlanningInFile]) and
 * the widget quick add ([quickAddToFile]). Each drives the exact function the
 * activity calls. The race pairs use the Ledger widget's mark-done, a writer
 * that can run at the same moment from another surface.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class ActivityWritersTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val keywords = OrgKeywords.DEFAULT
    private val original = "* TODO Alpha\nAlpha body.\n* TODO Beta\nSCHEDULED: <2026-12-01 Tue 09:00>\n"
    private val fake = FakeFileStore(mapOf("work.org" to original))
    private val store = GatedFileStore(fake)
    private val vault = Vault(store, keywords, parseDispatcher = mainDispatcherRule.dispatcher)
    private val settings = FakeSettingsRepository(
        GroveSettings(vaults = localVaults("content://vault/tree"), addIdToNewNotes = false, addCreatedToNewNotes = false),
    )
    private val now = LocalDateTime.parse("2026-12-01T09:00")

    private suspend fun disk(file: String = "work.org") = fake.read(file)

    private fun lineOf(text: String, title: String) =
        OrgParser.parse(text, keywords).headlines.first { it.title == title }.lineIndex

    private suspend fun ledgerDoneAlpha() {
        markLedgerRowDone(vault, "work.org", lineOf(disk(), "Alpha"), "Alpha", null, null, settings, now)
    }

    // ---- Reschedule ------------------------------------------------------------

    private val betaReminder = ReminderEntity(
        key = "work.org|Beta",
        fileName = "work.org",
        headingPath = "Beta",
        headingTitle = "Beta",
        headingLevel = 1,
        planningType = "SCHEDULED",
        triggerAtMillis = 0,
        notificationId = 1,
        isTask = true,
    )

    private val newDate = OrgTimestamp(LocalDate.parse("2026-12-05"))

    private suspend fun rescheduleBeta() =
        reschedulePlanningInFile(vault, betaReminder, PlanningDates(newDate, null, emptyList()))

    @Test
    fun `reschedule waits for the vault lock`() = runTest {
        assertWaitsForVaultLock(vault, snapshot = { disk() }, act = { launch { rescheduleBeta() } })
        assertTrue(disk().contains("* TODO Beta\nSCHEDULED: <2026-12-05"))
    }

    @Test
    fun `a reschedule that arrives during a widget mark-done lands after it`() = runTest {
        raceWrites(store, "work.org", first = { ledgerDoneAlpha() }, second = { rescheduleBeta() })

        val text = disk()
        assertTrue("widget mark-done lost:\n$text", text.contains("* DONE Alpha"))
        assertTrue("reschedule lost:\n$text", text.contains("* TODO Beta\nSCHEDULED: <2026-12-05"))
    }

    @Test
    fun `a widget mark-done that arrives during a reschedule lands after it`() = runTest {
        raceWrites(store, "work.org", first = { rescheduleBeta() }, second = { ledgerDoneAlpha() })

        val text = disk()
        assertTrue("widget mark-done lost:\n$text", text.contains("* DONE Alpha"))
        assertTrue("reschedule lost:\n$text", text.contains("* TODO Beta\nSCHEDULED: <2026-12-05"))
    }

    @Test
    fun `a reschedule after an external edit finds its heading where it moved and keeps the edit`() = runTest {
        fake.write("work.org", "* Synced from laptop\n$original")

        rescheduleBeta()

        val text = disk()
        assertTrue("external edit lost:\n$text", text.startsWith("* Synced from laptop\n* TODO Alpha\n"))
        assertTrue("reschedule hit the wrong heading:\n$text", text.contains("* TODO Beta\nSCHEDULED: <2026-12-05"))
        assertFalse("Alpha was rescheduled:\n$text", text.contains("* TODO Alpha\nSCHEDULED"))
    }

    @Test
    fun `a reschedule whose heading was renamed externally writes nothing`() = runTest {
        val renamed = original.replace("* TODO Beta", "* TODO Beta renamed")
        fake.write("work.org", renamed)

        assertNull(rescheduleBeta())
        assertEquals(renamed, disk())
    }

    // ---- Widget quick add ------------------------------------------------------

    private suspend fun quickAdd(headingPath: List<String> = listOf("Beta"), title: String = "Call Sam") =
        quickAddToFile(
            vault = vault,
            target = QuickAddTarget("work.org", headingPath),
            entry = "TODO $title",
            priority = null,
            dates = PlanningDates.None,
            settings = settings,
            nextId = { error("IDs are off in this test") },
            now = { now },
            composeDispatcher = mainDispatcherRule.dispatcher,
        )

    @Test
    fun `quick add waits for the vault lock`() = runTest {
        assertWaitsForVaultLock(vault, snapshot = { disk() }, act = { launch { quickAdd() } })
        assertTrue(disk().contains("** TODO Call Sam"))
    }

    @Test
    fun `a quick add that arrives during a widget mark-done lands after it`() = runTest {
        raceWrites(store, "work.org", first = { ledgerDoneAlpha() }, second = { quickAdd() })

        val text = disk()
        assertTrue("widget mark-done lost:\n$text", text.contains("* DONE Alpha"))
        assertTrue("quick add lost:\n$text", text.contains("** TODO Call Sam"))
    }

    @Test
    fun `a widget mark-done that arrives during a quick add lands after it`() = runTest {
        raceWrites(store, "work.org", first = { quickAdd() }, second = { ledgerDoneAlpha() })

        val text = disk()
        assertTrue("widget mark-done lost:\n$text", text.contains("* DONE Alpha"))
        assertTrue("quick add lost:\n$text", text.contains("** TODO Call Sam"))
    }

    @Test
    fun `a quick add after an external edit keeps the edit and files under the right heading`() = runTest {
        fake.write("work.org", "* Synced from laptop\n$original")

        assertTrue(quickAdd())

        val text = disk()
        assertTrue("external edit lost:\n$text", text.startsWith("* Synced from laptop\n* TODO Alpha\n"))
        val beta = text.indexOf("* TODO Beta")
        val entry = text.indexOf("** TODO Call Sam")
        assertTrue("entry not filed under Beta:\n$text", beta in 0 until entry)
    }

    @Test
    fun `a quick add whose heading was removed externally falls back to the bottom and keeps the text`() = runTest {
        fake.write("work.org", "* TODO Alpha\nAlpha body.\n")

        assertFalse(quickAdd())

        val text = disk()
        assertTrue("external edit lost:\n$text", text.startsWith("* TODO Alpha\nAlpha body.\n"))
        assertTrue("typed task lost:\n$text", text.contains("TODO Call Sam"))
    }
}
