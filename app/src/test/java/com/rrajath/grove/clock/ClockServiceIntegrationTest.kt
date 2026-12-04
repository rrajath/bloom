package com.rrajath.grove.clock

import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.RoomNoteIndex
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.clockedMinutes
import com.rrajath.grove.org.clocks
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * [ClockService] against a real in-memory index and a fake vault: one running
 * clock across files, the resolve gate for dangling clocks, re-finding a clock
 * after its lines moved or were closed elsewhere, unsaved-buffer bases, and
 * the clock-in / clock-out state switches.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class ClockServiceIntegrationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val keywords = OrgKeywords.parse("TODO NEXT | DONE")
    private val store = FakeFileStore(
        mapOf(
            "work.org" to "* TODO Alpha\n* TODO Beta\n",
            "home.org" to "* TODO Gamma\nBody.\n",
        ),
    )
    private val vaultFlow = MutableStateFlow<Vault?>(Vault(store, keywords, parseDispatcher = mainDispatcherRule.dispatcher))
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val settings = FakeSettingsRepository(GroveSettings())
    private val scope = CoroutineScope(mainDispatcherRule.dispatcher)
    private var now = LocalDateTime.parse("2026-10-30T09:00")
    private val reindexed = mutableListOf<String>()
    private val startSeconds = ClockStartSeconds()
    private val service = TestClockService.create(
        vaultFlow, db, store, settings, scope, keywords, now = { now }, onReindex = { reindexed += it },
        startSeconds = startSeconds,
    )

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private suspend fun doc(file: String) = OrgParser.parse(store.read(file), keywords)

    private suspend fun line(file: String, title: String) = doc(file).headlines.first { it.title == title }.lineIndex

    private suspend fun TestScope.indexed() {
        TestVaultSeeder.index(db, store, keywords)
        advanceUntilIdle()
    }

    /** A clock-in with the switch dialog already confirmed, unless [confirmed] says otherwise. */
    private suspend fun TestScope.clockIn(
        file: String,
        title: String,
        fixes: Map<ClockId, ClockFix> = emptyMap(),
        confirmed: Boolean = true,
    ): ClockResult {
        val result = service.clockIn(file, line(file, title), fixes = fixes, switchConfirmed = confirmed)
        advanceUntilIdle()
        return result
    }

    @Test
    fun `clocking in elsewhere closes the running clock at the same minute`() = runTest {
        indexed()
        clockIn("work.org", "Alpha")
        assertEquals(listOf("Alpha"), service.running.value.map { it.title })

        now = LocalDateTime.parse("2026-10-30T10:15")
        assertTrue(clockIn("home.org", "Gamma") is ClockResult.Done)

        val work = doc("work.org")
        val alpha = work.headlines.first { it.title == "Alpha" }
        assertNull(work.runningClock(alpha))
        assertEquals(75, work.clockedMinutes(alpha))
        val home = doc("home.org")
        assertEquals(LocalDateTime.parse("2026-10-30T10:15"), home.runningClock(home.headlines[0])?.start)
        assertEquals(listOf("Gamma"), service.running.value.map { it.title })
    }

    @Test
    fun `a decision reads open clocks fresh, not the shared observer's last emission`() = runTest {
        indexed()
        assertTrue(service.openClocks().isEmpty())
        // A clock synced in from Emacs lands in the index; nothing has run the
        // shared observer's re-query yet.
        store.write("home.org", "* TODO Gamma\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 08:00]\n:END:\nBody.\n")
        val stat = store.stat("home.org")!!
        RoomNoteIndex(db, { keywords }).indexNotebook(
            "home.org", "${stat.lastModified}:${stat.size}", store.read("home.org"), stat.lastModified, null,
        )

        assertEquals(listOf("Gamma"), service.openClocks().map { it.title })
    }

    @Test
    fun `a clock-in keeps its exact second for live timers, the file the minute`() = runTest {
        indexed()
        now = LocalDateTime.parse("2026-10-30T09:00:45")
        clockIn("work.org", "Alpha")

        val stamp = LocalDateTime.parse("2026-10-30T09:00")
        val work = doc("work.org")
        assertEquals(stamp, work.runningClock(work.headlines[0])?.start)
        val running = service.running.value.single()
        assertEquals(now, startSeconds.displayStart(running.start, running.fileName))
    }

    @Test
    fun `resuming a running clock keeps its first exact second`() = runTest {
        indexed()
        now = LocalDateTime.parse("2026-10-30T09:00:10")
        clockIn("work.org", "Alpha")
        now = LocalDateTime.parse("2026-10-30T09:00:50")
        assertEquals(ClockResult.Continues, clockIn("work.org", "Alpha"))
        val running = service.running.value.single()
        assertEquals(LocalDateTime.parse("2026-10-30T09:00:10"), startSeconds.displayStart(running.start, running.fileName))
    }

    @Test
    fun `each clock write reindexes each written file exactly once`() = runTest {
        indexed()
        clockIn("work.org", "Alpha")
        assertEquals(listOf("work.org"), reindexed)

        reindexed.clear()
        now = LocalDateTime.parse("2026-10-30T10:15")
        clockIn("home.org", "Gamma")
        // Closing Alpha writes work.org, opening Gamma writes home.org: one pass each.
        assertEquals(listOf("home.org", "work.org"), reindexed.sorted())

        reindexed.clear()
        service.clockOut(service.running.value.single())
        advanceUntilIdle()
        assertEquals(listOf("home.org"), reindexed)
    }

    @Test
    fun `clocking in on the running heading continues it`() = runTest {
        indexed()
        clockIn("work.org", "Alpha")
        now = now.plusMinutes(5)
        assertEquals(ClockResult.Continues, clockIn("work.org", "Alpha"))
        assertEquals(1, doc("work.org").let { d -> d.clocks(d.headlines[0]).size })
    }

    @Test
    fun `a clock open for half a day is resolved before it is closed`() = runTest {
        store.write("work.org", "* TODO Alpha\n:LOGBOOK:\nCLOCK: [2026-10-29 Thu 17:00]\n:END:\n* TODO Beta\n")
        indexed()

        val ask = clockIn("work.org", "Beta") as ClockResult.NeedsResolution
        assertEquals(listOf("Alpha"), ask.clocks.map { it.title })
        // Nothing was written while asking.
        assertNull(doc("work.org").let { d -> d.runningClock(d.headlines[1]) })

        val stop = LocalDateTime.parse("2026-10-29T18:30")
        assertTrue(clockIn("work.org", "Beta", mapOf(ask.clocks[0].id to ClockFix.OutAt(stop))) is ClockResult.Done)
        val work = doc("work.org")
        assertEquals(90, work.clockedMinutes(work.headlines[0]))
        assertEquals(now, work.runningClock(work.headlines[1])?.start)
    }

    @Test
    fun `several open clocks are each resolved as asked`() = runTest {
        store.write(
            "work.org",
            "* TODO Alpha\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 08:00]\n:END:\n" +
                "* TODO Beta\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 08:30]\n:END:\n",
        )
        indexed()

        val ask = clockIn("home.org", "Gamma") as ClockResult.NeedsResolution
        val alpha = ask.clocks.first { it.title == "Alpha" }
        val beta = ask.clocks.first { it.title == "Beta" }
        clockIn("home.org", "Gamma", mapOf(alpha.id to ClockFix.Cancel, beta.id to ClockFix.Keep))

        val work = doc("work.org")
        assertTrue(work.clocks(work.headlines[0]).isEmpty())
        assertEquals(LocalDateTime.parse("2026-10-30T08:30"), work.runningClock(work.headlines[1])?.start)
        assertEquals(setOf("Beta", "Gamma"), service.running.value.map { it.title }.toSet())
    }

    @Test
    fun `open clocks sharing a stamp in one file are resolved one by one`() = runTest {
        store.write(
            "work.org",
            "* TODO Alpha\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 08:00]\n:END:\n" +
                "* TODO Beta\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 08:00]\n:END:\n",
        )
        indexed()

        val ask = clockIn("home.org", "Gamma") as ClockResult.NeedsResolution
        assertEquals(2, ask.clocks.map { it.id }.toSet().size)
        clockIn("home.org", "Gamma", ask.clocks.associate { it.id to ClockFix.Cancel })

        val work = doc("work.org")
        assertTrue(work.clocks(work.headlines[0]).isEmpty())
        assertTrue(work.clocks(work.headlines[1]).isEmpty())
        assertEquals(listOf("Gamma"), service.running.value.map { it.title })
    }

    @Test
    fun `of two clocks sharing a stamp, the one picked is closed and the other kept`() = runTest {
        store.write(
            "work.org",
            "* TODO Alpha\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 08:00]\n:END:\n" +
                "* TODO Beta\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 08:00]\n:END:\n",
        )
        indexed()

        val ask = clockIn("home.org", "Gamma") as ClockResult.NeedsResolution
        val alpha = ask.clocks.first { it.title == "Alpha" }
        val beta = ask.clocks.first { it.title == "Beta" }
        clockIn("home.org", "Gamma", mapOf(alpha.id to ClockFix.Keep, beta.id to ClockFix.OutAt(now)))

        val work = doc("work.org")
        assertEquals(LocalDateTime.parse("2026-10-30T08:00"), work.runningClock(work.headlines[0])?.start)
        assertNull(work.runningClock(work.headlines[1]))
        assertEquals(60, work.clockedMinutes(work.headlines[1]))
    }

    @Test
    fun `clocking out finds the clock after lines moved above it`() = runTest {
        indexed()
        clockIn("home.org", "Gamma")
        val clock = service.running.value.single()
        // An external edit the index hasn't seen yet.
        store.write("home.org", "#+TITLE: Home\n\n" + store.read("home.org"))

        now = LocalDateTime.parse("2026-10-30T09:40")
        assertTrue(service.clockOut(clock) is ClockResult.Done)
        val home = doc("home.org")
        assertEquals(40, home.clockedMinutes(home.headlines[0]))
    }

    @Test
    fun `a clock id alone, as a notification action sends it, finds the clock without a line`() = runTest {
        indexed()
        clockIn("home.org", "Gamma")
        val id = service.running.value.single().id
        store.write("home.org", "#+TITLE: Home\n\n" + store.read("home.org"))

        now = LocalDateTime.parse("2026-10-30T09:25")
        assertTrue(service.clockOut(id) is ClockResult.Done)
        val home = doc("home.org")
        assertEquals(25, home.clockedMinutes(home.headlines[0]))
    }

    @Test
    fun `a clock write waits for a vault write already holding the lock`() = runTest {
        indexed()
        val vault = vaultFlow.value!!
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val writer = launch {
            vault.withWriteLock {
                gate.await()
                store.write("home.org", "* TODO Gamma\nBody, from another writer.\n")
            }
        }
        advanceUntilIdle()
        val clock = async { service.clockIn("home.org", 0) }
        advanceUntilIdle()
        assertTrue("clock-in ran while another writer held the lock", !clock.isCompleted)

        gate.complete(Unit)
        writer.join()
        assertTrue(clock.await() is ClockResult.Done)
        // Built on the other writer's text, not the one from before it.
        assertTrue(store.read("home.org").contains("Body, from another writer."))
        assertTrue(store.read("home.org").contains("CLOCK: [2026-10-30 Fri 09:00]"))
    }

    @Test
    fun `a clock closed elsewhere is not found, and nothing is written`() = runTest {
        indexed()
        clockIn("home.org", "Gamma")
        val clock = service.running.value.single()
        store.write("home.org", "* TODO Gamma\nBody.\n")
        val before = store.read("home.org")

        assertEquals(ClockResult.NotFound, service.clockOut(clock))
        assertEquals(before, store.read("home.org"))
    }

    @Test
    fun `a base document's unsaved edits go to disk with the clock`() = runTest {
        indexed()
        val base = OrgParser.parse("* TODO Gamma\nBody, edited.\n", keywords)
        val result = service.clockIn("home.org", 0, base = base) as ClockResult.Done
        advanceUntilIdle()

        assertTrue(store.read("home.org").contains("Body, edited."))
        // Undo goes back to the edited text, not to what was on disk.
        assertEquals(base.text, result.writes.single().before)
    }

    @Test
    fun `clocking in and out switch states as configured`() = runTest {
        settings.update { it.copy(clockInState = "NEXT", clockOutState = "DONE") }
        indexed()
        clockIn("home.org", "Gamma")
        assertEquals("NEXT", doc("home.org").headlines[0].keyword)

        now = LocalDateTime.parse("2026-10-30T09:20")
        service.clockOut(service.running.value.single())
        advanceUntilIdle()
        val home = doc("home.org")
        val gamma = home.headlines[0]
        assertEquals("DONE", gamma.keyword)
        assertEquals(20, home.clockedMinutes(gamma))
        assertTrue(service.running.value.isEmpty())
    }

    @Test
    fun `a clock-out state switch that auto-archives writes both files with undo for each`() = runTest {
        store.write("archive.org", "#+TITLE: Archive\n")
        settings.update {
            it.copy(clockOutState = "DONE", autoArchiveDoneItems = true, autoArchiveFile = "archive.org")
        }
        indexed()
        clockIn("home.org", "Gamma")
        val homeBefore = store.read("home.org")
        reindexed.clear()

        now = LocalDateTime.parse("2026-10-30T09:20")
        val result = service.clockOut(service.running.value.single()) as ClockResult.Done
        advanceUntilIdle()

        assertTrue("Gamma left home.org", doc("home.org").headlines.none { it.title == "Gamma" })
        val archive = doc("archive.org")
        val gamma = archive.headlines.single { it.title == "Gamma" }
        assertEquals("DONE", gamma.keyword)
        assertEquals("the closed clock moved with it", 20, archive.clockedMinutes(gamma))
        assertTrue(service.running.value.isEmpty())

        val befores = result.writes.associate { it.fileName to it.before }
        assertEquals(setOf("home.org", "archive.org"), befores.keys)
        assertEquals(homeBefore, befores["home.org"])
        assertEquals("#+TITLE: Archive\n", befores["archive.org"])
        assertEquals("each written file reindexed once", listOf("archive.org", "home.org"), reindexed.sorted())
    }

    // --- switch confirmation ---------------------------------------------

    @Test
    fun `clocking in while another clock runs asks to switch and writes nothing`() = runTest {
        indexed()
        clockIn("work.org", "Alpha")
        val workBefore = store.read("work.org")
        val homeBefore = store.read("home.org")

        val ask = clockIn("home.org", "Gamma", confirmed = false) as ClockResult.NeedsSwitch
        assertEquals("Alpha", ask.current.title)
        assertEquals(workBefore, store.read("work.org"))
        assertEquals(homeBefore, store.read("home.org"))
        assertEquals(listOf("Alpha"), service.running.value.map { it.title })
    }

    @Test
    fun `no switch is asked with no other clock running`() = runTest {
        indexed()
        assertTrue(clockIn("work.org", "Alpha", confirmed = false) is ClockResult.Done)
    }

    @Test
    fun `a dangling clock asks only to resolve, not to switch`() = runTest {
        store.write("work.org", "* TODO Alpha\n:LOGBOOK:\nCLOCK: [2026-10-29 Thu 17:00]\n:END:\n* TODO Beta\n")
        indexed()
        assertTrue(clockIn("home.org", "Gamma", confirmed = false) is ClockResult.NeedsResolution)
    }

    // --- buffer clocking ---------------------------------------------------

    private suspend fun bufferOf(text: String) = OrgParser.parse(text, keywords)

    @Test
    fun `a buffer clock-in changes only the buffer`() = runTest {
        indexed()
        val before = store.read("home.org")
        val buffer = bufferOf("* TODO Gamma\nBody, edited.\n")

        val result = service.clockInBuffer("home.org", buffer, 0) as ClockResult.Done
        advanceUntilIdle()

        assertEquals(before, store.read("home.org"))
        assertTrue(result.writes.isEmpty())
        val out = bufferOf(result.buffer!!)
        assertEquals(now, out.runningClock(out.headlines[0])?.start)
        assertTrue(result.buffer!!.contains("Body, edited."))
        assertTrue("nothing reindexed", reindexed.isEmpty())
    }

    @Test
    fun `a buffer clock-in asks to switch, then closes another file's clock on disk`() = runTest {
        indexed()
        clockIn("work.org", "Alpha")
        now = LocalDateTime.parse("2026-10-30T10:00")
        val homeBefore = store.read("home.org")
        val buffer = bufferOf(homeBefore)

        assertTrue(service.clockInBuffer("home.org", buffer, 0) is ClockResult.NeedsSwitch)
        val result = service.clockInBuffer("home.org", buffer, 0, switchConfirmed = true) as ClockResult.Done
        advanceUntilIdle()

        val work = doc("work.org")
        assertNull(work.runningClock(work.headlines[0]))
        assertEquals(60, work.clockedMinutes(work.headlines[0]))
        assertEquals(listOf("work.org"), result.writes.map { it.fileName })
        assertEquals(homeBefore, store.read("home.org"))
        assertTrue(result.buffer!!.contains("CLOCK: [2026-10-30 Fri 10:00]"))
    }

    @Test
    fun `a clock running in the same buffer is closed in the buffer, not on disk`() = runTest {
        indexed()
        clockIn("work.org", "Alpha")
        val diskBefore = store.read("work.org")
        now = LocalDateTime.parse("2026-10-30T09:30")
        val buffer = bufferOf(diskBefore)

        val result = service.clockInBuffer("work.org", buffer, line("work.org", "Beta"), switchConfirmed = true) as ClockResult.Done
        advanceUntilIdle()

        assertTrue(result.writes.isEmpty())
        assertEquals(diskBefore, store.read("work.org"))
        val out = bufferOf(result.buffer!!)
        val alpha = out.headlines.first { it.title == "Alpha" }
        val beta = out.headlines.first { it.title == "Beta" }
        assertNull(out.runningClock(alpha))
        assertEquals(30, out.clockedMinutes(alpha))
        assertEquals(now, out.runningClock(beta)?.start)
    }

    @Test
    fun `a clock elsewhere in the buffer's file, outside the buffer, is closed on disk`() = runTest {
        indexed()
        clockIn("work.org", "Alpha")
        now = LocalDateTime.parse("2026-10-30T09:45")
        // The editor holds Beta's subtree only.
        val buffer = bufferOf("* TODO Beta\n")

        val result = service.clockInBuffer("work.org", buffer, 0, switchConfirmed = true) as ClockResult.Done
        advanceUntilIdle()

        assertEquals(listOf("work.org"), result.writes.map { it.fileName })
        val work = doc("work.org")
        assertNull(work.runningClock(work.headlines.first { it.title == "Alpha" }))
        assertTrue("Beta's clock is only in the buffer", work.clocks(work.headlines.first { it.title == "Beta" }).isEmpty())
        assertTrue(result.buffer!!.contains("CLOCK: [2026-10-30 Fri 09:45]"))
        val w = result.writes.single()
        assertTrue(w.revisionBefore != null && w.revisionBefore != w.revisionAfter)
        // The revision an editor rebases onto is the file's revision on disk now.
        assertEquals(vaultFlow.value!!.revision("work.org"), w.revisionAfter)
    }

    @Test
    fun `a capture draft with no file closes the running clock on disk`() = runTest {
        indexed()
        clockIn("work.org", "Alpha")
        val result = service.clockInBuffer(null, bufferOf("* TODO Draft\n"), 0, switchConfirmed = true) as ClockResult.Done
        advanceUntilIdle()

        assertTrue(service.running.value.isEmpty())
        assertTrue(result.buffer!!.contains("CLOCK: ["))
    }

    @Test
    fun `buffer clock-out and cancel change only the buffer`() = runTest {
        indexed()
        val open = "* TODO Gamma\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 08:00]\n:END:\n"
        val out = bufferOf(service.clockOutBuffer(bufferOf(open), 0)!!)
        assertEquals(60, out.clockedMinutes(out.headlines[0]))
        assertEquals("* TODO Gamma", service.cancelBuffer(bufferOf(open), 0)!!.trimEnd())
        assertNull(service.clockOutBuffer(bufferOf("* TODO Gamma\n"), 0))
        assertTrue(reindexed.isEmpty())
    }

    @Test
    fun `cold-start clockIn reads open clocks from Room even before running StateFlow emits`() = runTest {
        store.write("work.org", "* TODO Alpha\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 08:30]\n:END:\n* TODO Beta\n")
        indexed()
        // Fresh ClockService whose `running` StateFlow still holds its emptyList() seed.
        val coldScope = CoroutineScope(kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        try {
            val cold = TestClockService.create(
                vaultFlow, db, store, settings, coldScope, keywords, now = { now },
            )
            assertTrue("precondition: cold StateFlow still seeded empty", cold.running.value.isEmpty())

            val result = cold.clockIn("home.org", line("home.org", "Gamma"), switchConfirmed = false)
            assertTrue("expected NeedsSwitch, got $result", result is ClockResult.NeedsSwitch)
            assertEquals("Alpha", (result as ClockResult.NeedsSwitch).current.title)
        } finally {
            coldScope.cancel()
        }
    }

    @Test
    fun `capture draft with same-minute clock still closes running disk clock`() = runTest {
        indexed()
        clockIn("work.org", "Alpha") // clocked in at 09:00
        // Unsaved capture draft (fileName == null) with a clock started in the same minute (09:00).
        val draft = bufferOf("* TODO Draft A\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 09:00]\n:END:\n* TODO Draft B\n")

        val result = service.clockInBuffer(null, draft, 4, switchConfirmed = true)
        assertTrue("expected NeedsResolution for 2 open clocks (draft + disk), got $result", result is ClockResult.NeedsResolution)
        val openFiles = (result as ClockResult.NeedsResolution).clocks.map { it.fileName }.toSet()
        assertTrue("disk clock must still be included", "work.org" in openFiles)
    }

    @Test
    fun `switching clock in the same minute to a heading above in the same file switches cleanly`() = runTest {
        indexed()
        // Clock in on Beta (below Alpha in work.org) at 09:00.
        clockIn("work.org", "Beta")
        // Within the same minute (09:00), switch clock to Alpha (above Beta).
        val result = service.clockIn("work.org", line("work.org", "Alpha"), switchConfirmed = true)
        assertTrue("expected Done, got $result", result is ClockResult.Done)
        advanceUntilIdle()

        val doc = bufferOf(store.read("work.org"))
        val alpha = doc.headlines.first { it.title == "Alpha" }
        val beta = doc.headlines.first { it.title == "Beta" }
        assertTrue("Alpha should have a running clock", doc.clocks(alpha).any { it.isRunning })
        assertTrue("Beta's clock should be closed or removed", doc.clocks(beta).none { it.isRunning })
    }

    @Test
    fun `switching clock in buffer in the same minute to a heading above switches cleanly`() = runTest {
        indexed()
        val buf = bufferOf("* TODO Alpha\n* TODO Beta\n:LOGBOOK:\nCLOCK: [2026-10-30 Fri 09:00]\n:END:\n")
        // Within the same minute (09:00), switch clock to Alpha (line 0, above Beta).
        val result = service.clockInBuffer("work.org", buf, 0, switchConfirmed = true) as ClockResult.Done

        val doc = bufferOf(result.buffer!!)
        val alpha = doc.headlines.first { it.title == "Alpha" }
        val beta = doc.headlines.first { it.title == "Beta" }
        assertTrue("Alpha should have a running clock", doc.clocks(alpha).any { it.isRunning })
        assertTrue("Beta's clock should be closed or removed", doc.clocks(beta).none { it.isRunning })
    }
}
