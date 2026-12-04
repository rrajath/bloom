package com.rrajath.grove.reminders

import com.rrajath.grove.data.ReminderDao
import com.rrajath.grove.data.ReminderEntity
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.settings.ReminderLeadTime
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * A DEADLINE's own pre-warning cookie (`-3d`, `-2h`) earns a second reminder,
 * [PlanningType.DEADLINE_WARNING], fired that far ahead of the deadline's own.
 * The cookie is ignored for this on SCHEDULED (a delay there) and bare active
 * stamps, and the digest never counts the warning.
 */
class DeadlinePrewarningTest {

    private val zone = ZoneId.of("UTC")
    private val nineAm = LocalTime.of(9, 0)

    private fun millis(mo: Int, d: Int, h: Int, mi: Int = 0) =
        LocalDateTime.of(2026, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private fun plan(
        text: String,
        now: Long = millis(11, 1, 0),
        lead: ReminderLeadTime = ReminderLeadTime.AT_TIME,
        notifyUntimed: Boolean = false,
    ) = ReminderPlanning.desiredReminders(
        "a.org", OrgParser.parse(text), nineAm, remindersEnabled = true, leadTime = lead,
        notifyUntimed = notifyUntimed, zone = zone, nowMillis = now,
    )

    private fun List<ReminderEntity>.of(title: String, type: PlanningType) =
        filter { it.headingTitle == title && it.planningType == type.storageKey }

    // --- which stamps get a pre-warning ---

    @Test
    fun `a DEADLINE cookie warns that far ahead, keeping the deadline's own reminder`() {
        val result = plan(
            "* TODO Days\nDEADLINE: <2026-11-10 Tue 17:00 -3d>\n" +
                "* TODO Hours\nDEADLINE: <2026-11-10 Tue 17:00 -2h>\n" +
                "* TODO Week\nDEADLINE: <2026-11-10 Tue 17:00 -1w>\n",
            lead = ReminderLeadTime.MIN_15,
        )
        // Lead time applies to the warning the same way it does to the deadline.
        assertEquals(millis(11, 10, 16, 45), result.of("Days", PlanningType.DEADLINE).single().triggerAtMillis)
        assertEquals(millis(11, 7, 16, 45), result.of("Days", PlanningType.DEADLINE_WARNING).single().triggerAtMillis)
        assertEquals(millis(11, 10, 14, 45), result.of("Hours", PlanningType.DEADLINE_WARNING).single().triggerAtMillis)
        assertEquals(millis(11, 3, 16, 45), result.of("Week", PlanningType.DEADLINE_WARNING).single().triggerAtMillis)
        assertEquals("-3d", result.of("Days", PlanningType.DEADLINE_WARNING).single().warning)
        assertEquals("-2h", result.of("Hours", PlanningType.DEADLINE_WARNING).single().warning)
    }

    @Test
    fun `a date-only DEADLINE warns at the reminder time, and follows the untimed opt-in`() {
        val off = plan("* TODO Report\nDEADLINE: <2026-11-10 Tue -3d>\n", notifyUntimed = false)
        val on = plan("* TODO Report\nDEADLINE: <2026-11-10 Tue -3d>\n", notifyUntimed = true)
        val warnOff = off.of("Report", PlanningType.DEADLINE_WARNING).single()
        val warnOn = on.of("Report", PlanningType.DEADLINE_WARNING).single()
        assertEquals(millis(11, 7, 9), warnOff.triggerAtMillis)
        assertEquals(false, warnOff.firesOwnNotification)
        assertEquals(true, warnOn.firesOwnNotification)
        assertEquals("09:00", warnOn.defaultTime)
    }

    @Test
    fun `only a DEADLINE with its own non-zero cookie gets a pre-warning`() {
        val result = plan(
            "* TODO No cookie\nDEADLINE: <2026-11-10 Tue 17:00>\n" +
                "* TODO Zero\nDEADLINE: <2026-11-10 Tue 17:00 -0d>\n" +
                "* TODO Scheduled\nSCHEDULED: <2026-11-10 Tue 17:00 -3d>\n" +
                "* Event\n<2026-11-10 Tue 17:00 -3d>\n" +
                "* DONE Finished\nDEADLINE: <2026-11-10 Tue 17:00 -3d>\n",
        )
        assertTrue(result.none { it.planningType == PlanningType.DEADLINE_WARNING.storageKey })
    }

    @Test
    fun `the pre-warning is its own row, never touching the deadline row's key or id`() {
        val result = plan("* TODO Report\nSCHEDULED: <2026-11-05 Thu> DEADLINE: <2026-11-10 Tue 17:00 -3d>\n")
        assertEquals(3, result.size)
        assertEquals(3, result.map { it.key }.toSet().size)
        assertEquals(3, result.map { it.notificationId }.toSet().size)
        // Adding the cookie leaves the SCHEDULED and DEADLINE rows exactly as they were.
        val without = plan("* TODO Report\nSCHEDULED: <2026-11-05 Thu> DEADLINE: <2026-11-10 Tue 17:00>\n")
        assertEquals(
            without.map { it.key to it.triggerAtMillis }.toSet(),
            result.filter { it.planningType != PlanningType.DEADLINE_WARNING.storageKey }
                .map { it.key to it.triggerAtMillis }.toSet(),
        )
    }

    // --- repeating deadlines ---

    @Test
    fun `a repeating DEADLINE warns ahead of each occurrence`() {
        val ts = OrgTimestamp.parse("<2026-10-28 Wed 12:00 +1w -2d>")!!
        // Nov 4's warning (Nov 2 12:00) is past; Nov 11's is Nov 9 12:00.
        assertEquals(
            millis(11, 9, 12),
            ReminderPlanning.nextTriggerMillis(ts, nineAm, millis(11, 4, 10), zone, prewarn = true),
        )
    }

    @Test
    fun `a long pre-warning on a short repeat still finds its next warning`() {
        // Daily deadline warned two weeks ahead: the next warning after Nov 20 12:00
        // is for the Dec 5 occurrence, at Nov 21 10:00.
        val ts = OrgTimestamp.parse("<2026-11-01 Sun 10:00 +1d -2w>")!!
        assertEquals(
            millis(11, 21, 10),
            ReminderPlanning.nextTriggerMillis(ts, nineAm, millis(11, 20, 12), zone, prewarn = true),
        )
    }

    // --- reconciler: arming and rolling ---

    private class FakeReminderDao : ReminderDao {
        val rows = LinkedHashMap<String, ReminderEntity>()
        override suspend fun forFile(fileName: String) = rows.values.filter { it.fileName == fileName }
        override suspend fun all() = rows.values.toList()
        override suspend fun get(key: String) = rows[key]
        override suspend fun pending() = rows.values.filter { it.pendingPermission }
        override suspend fun overdueUnfired(now: Long) =
            rows.values.filter { !it.pendingPermission && it.firedAt == null && it.triggerAtMillis <= now }
        override fun pendingCountFlow(now: Long): Flow<Int> = flowOf(0)
        override suspend fun futureCount(now: Long) = rows.values.count { it.triggerAtMillis > now }
        override suspend fun upsert(reminder: ReminderEntity) { rows[reminder.key] = reminder }
        override suspend fun markFired(key: String, firedAt: Long) {
            rows[key]?.let { rows[key] = it.copy(firedAt = firedAt) }
        }
        override suspend fun delete(key: String) { rows.remove(key) }
        override suspend fun clearAll() { rows.clear() }
    }

    private fun reconciler(dao: ReminderDao, clock: Long, notified: MutableList<String>) = ReminderReconciler(
        context = null,
        dao = dao,
        clock = { clock },
        hasPermission = { true },
        notify = { notified += it.planningType },
        scheduleAlarm = {},
        cancelAlarm = {},
        zone = { zone },
    )

    @Test
    fun `a cookie added once the warning window is open arms the deadline without a stale warning`() = runTest {
        val dao = FakeReminderDao()
        val notified = mutableListOf<String>()
        // Nov 9: the -3d warning (Nov 7) has already passed.
        reconciler(dao, millis(11, 9, 8), notified).reconcileFile(
            "a.org", OrgParser.parse("* TODO Report\nDEADLINE: <2026-11-10 Tue 17:00 -3d>\n"),
            nineAm, remindersEnabled = true,
        )
        assertTrue(notified.isEmpty())
        val deadline = dao.rows.values.single { it.planningType == PlanningType.DEADLINE.storageKey }
        assertNull(deadline.firedAt)
        assertEquals(millis(11, 10, 17), deadline.triggerAtMillis)
    }

    @Test
    fun `a fired repeating pre-warning rolls to the next occurrence's warning`() = runTest {
        val dao = FakeReminderDao()
        val warn = plan("* TODO Rent\nDEADLINE: <2026-11-05 Thu 12:00 +1w -2d>\n", now = millis(11, 1, 0))
            .of("Rent", PlanningType.DEADLINE_WARNING).single()
        assertEquals(millis(11, 3, 12), warn.triggerAtMillis)
        dao.rows[warn.key] = warn

        reconciler(dao, millis(11, 3, 12), mutableListOf()).rollForward(warn)

        assertEquals(millis(11, 10, 12), dao.rows.getValue(warn.key).triggerAtMillis)
    }

    @Test
    fun `a date-only repeating hour pre-warning keeps its time after every roll`() = runTest {
        val dao = FakeReminderDao()
        val warn = plan("* TODO Pills\nDEADLINE: <2026-11-02 Mon +1d -2h>\n", now = millis(11, 1, 0), notifyUntimed = true)
            .of("Pills", PlanningType.DEADLINE_WARNING).single()
        assertEquals(millis(11, 2, 7), warn.triggerAtMillis)
        dao.rows[warn.key] = warn

        reconciler(dao, millis(11, 2, 7), mutableListOf()).rollForward(warn)
        reconciler(dao, millis(11, 3, 7), mutableListOf()).rollForward(dao.rows.getValue(warn.key))

        assertEquals(millis(11, 4, 7), dao.rows.getValue(warn.key).triggerAtMillis)
    }

    // --- digest ---

    @Test
    fun `the digest never counts a pre-warning`() {
        val rows = plan("* TODO Report\nDEADLINE: <2026-11-10 Tue -3d>\n")
        // The warning lands Nov 7; the deadline is still ahead, so nothing is due.
        assertEquals(0, ReminderDigest.count(rows, LocalDate.of(2026, 11, 7), zone))
        // On the deadline, the heading counts once, not once per row.
        assertEquals(1, ReminderDigest.count(rows, LocalDate.of(2026, 11, 10), zone))
    }

    // --- Complete from the pre-warning notification ---

    @Test
    fun `Complete on a repeating event's pre-warning advances its DEADLINE in the file`() = runTest {
        val text = "* Rent\nDEADLINE: <2026-11-05 Thu +1m -3d>\nPay it.\n"
        val store = FakeFileStore(mapOf("a.org" to text))
        val vault = Vault(store, OrgKeywords.DEFAULT, parseDispatcher = UnconfinedTestDispatcher(testScheduler))
        val warn = plan(text).of("Rent", PlanningType.DEADLINE_WARNING).single()

        completeReminderInFile(vault, warn, doneKeyword = null, FakeSettingsRepository(), LocalDateTime.of(2026, 11, 2, 9, 0))

        assertEquals("* Rent\nDEADLINE: <2026-12-05 Sat +1m -3d>\nPay it.\n", store.read("a.org"))
    }

    @Test
    fun `a pre-warning acts on the DEADLINE line`() {
        assertEquals(com.rrajath.grove.org.PlanningKind.DEADLINE, PlanningType.DEADLINE_WARNING.planningKind)
    }
}
