package com.rrajath.grove.sync

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.settings.SyncMode
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.OrgFixtures
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.FileEntry
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.RemoteVaultStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Pins which events start a sync pass in each [SyncMode], and how requests coalesce. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SyncTriggerCharacterizationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = FakeFileStore(OrgFixtures.all)
    private val db: GroveDatabase =
        InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val syncScope = CoroutineScope(mainDispatcherRule.dispatcher)

    private var passes = 0

    /** When set, each pass waits here before listing the vault. */
    private var gate: CompletableDeferred<Unit>? = null

    private val manager = SyncManager(
        context = app,
        scope = syncScope,
        database = db,
        beforeSyncPass = { _, _ ->
            passes++
            gate?.await()
            false
        },
    )

    @After
    fun tearDown() {
        syncScope.cancel()
        db.close()
    }

    /** Long enough for the coalescer's debounce and the pass, short of a poll tick. */
    private fun TestScope.settle() {
        advanceTimeBy(1_000)
        runCurrent()
    }

    /** Past two poll ticks: one to seed or compare, one to compare again. */
    private fun TestScope.pollTwice() {
        advanceTimeBy(21_000)
        runCurrent()
    }

    private fun TestScope.attach() {
        manager.attach(store)
        settle()
        passes = 0
    }

    /** Passes started by each step: foreground, an outside change while open, background. */
    private suspend fun TestScope.passesFor(mode: SyncMode): List<Int> {
        attach()
        fun take() = passes.also { passes = 0 }

        manager.onAppForeground(mode)
        settle()
        val foreground = take()

        pollTwice()
        val quiet = take()
        store.write("reading-list.org", "* Changed outside the app\n")
        pollTwice()
        val changed = take()

        manager.onAppBackground(mode)
        settle()
        val background = take()

        store.write("reading-list.org", "* Changed again while in the background\n")
        pollTwice()
        val afterBackground = take()

        return listOf(foreground, quiet, changed, background, afterBackground)
    }

    @Test
    fun `attaching a store syncs once`() = runTest {
        manager.attach(store)
        settle()

        assertEquals(1, passes)
    }

    @Test
    fun `manual mode never syncs on its own`() = runTest {
        assertEquals(listOf(0, 0, 0, 0, 0), passesFor(SyncMode.MANUAL))
    }

    @Test
    fun `on open and close mode syncs on foreground and background only`() = runTest {
        assertEquals(listOf(1, 0, 0, 1, 0), passesFor(SyncMode.ON_OPEN_CLOSE))
    }

    @Test
    fun `periodic mode syncs on foreground and background without polling`() = runTest {
        assertEquals(listOf(1, 0, 0, 1, 0), passesFor(SyncMode.PERIODIC))
    }

    @Test
    fun `continuous mode also syncs when a poll sees a change, until backgrounded`() = runTest {
        assertEquals(listOf(1, 0, 1, 1, 0), passesFor(SyncMode.CONTINUOUS))
    }

    /** [store], counting how often it is listed. */
    private inner class CountingStore : FileStore by store {
        var lists = 0

        override suspend fun list(): List<FileEntry> {
            lists++
            return store.list()
        }
    }

    /** Listings by the poll alone in a minute in the foreground; the passes before it aren't counted. */
    private fun TestScope.pollsInAMinute(counting: CountingStore): Int {
        settle()
        counting.lists = 0
        advanceTimeBy(60_000)
        runCurrent()
        return counting.lists
    }

    private fun serverVault(files: FileStore) = RemoteVaultStore("vault-1", files, onChange = {})

    // These two stop the poll before they assert: a failed test that leaves it running never ends,
    // because runTest then advances the clock from one poll to the next forever.

    @Test
    fun `continuous mode polls a local folder but not the working copy of a server vault`() = runTest {
        val local = CountingStore()
        manager.attach(local)
        manager.onAppForeground(SyncMode.CONTINUOUS)
        val localPolls = pollsInAMinute(local)
        manager.onAppBackground(SyncMode.CONTINUOUS)

        val workingCopy = CountingStore()
        manager.attach(serverVault(workingCopy))
        manager.onAppForeground(SyncMode.CONTINUOUS)
        val serverPolls = pollsInAMinute(workingCopy)
        manager.onAppBackground(SyncMode.CONTINUOUS)

        assertEquals(6, localPolls)
        assertEquals(0, serverPolls)
    }

    @Test
    fun `polling follows the vault when it changes while the app is open`() = runTest {
        manager.onAppForeground(SyncMode.CONTINUOUS)
        val workingCopy = CountingStore()
        val local = CountingStore()

        manager.attach(serverVault(workingCopy))
        val onServer = pollsInAMinute(workingCopy)

        manager.attach(local)
        val afterSwitchToFolder = pollsInAMinute(local)
        passes = 0
        store.write("reading-list.org", "* Changed outside the app\n")
        pollTwice()
        val passesForOutsideChange = passes

        manager.attach(serverVault(workingCopy))
        val oldFolder = pollsInAMinute(local)

        manager.onAppBackground(SyncMode.CONTINUOUS)
        manager.attach(local)
        val inBackground = pollsInAMinute(local)

        assertEquals("server vault", 0, onServer)
        assertEquals("switched to a folder", 6, afterSwitchToFolder)
        assertEquals("an outside change syncs", 1, passesForOutsideChange)
        assertEquals("the old folder is left alone", 0, oldFolder)
        assertEquals("in the background", 0, inBackground)
    }

    @Test
    fun `only periodic mode leaves periodic work scheduled`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            app,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        fun pending() = WorkManager.getInstance(app)
            .getWorkInfosForUniqueWork("grove-periodic-sync").get()
            .count { it.state == WorkInfo.State.ENQUEUED }

        SyncMode.entries.filter { it != SyncMode.PERIODIC }.forEach { other ->
            manager.schedulePeriodic(SyncMode.PERIODIC, 30)
            assertEquals(1, pending())
            manager.schedulePeriodic(other, 30)
            assertEquals("$other", 0, pending())
        }
    }

    @Test
    fun `a burst of requests runs one pass with the last reason`() = runTest {
        attach()

        repeat(5) { manager.requestSync("burst $it") }
        advanceUntilIdle()

        assertEquals(1, passes)
        val log = db.syncLogDao().recent(200).first().map { it.message }
        assertEquals(listOf("sync started (burst 4)"), log.filter { "burst" in it })
    }

    @Test
    fun `requests made during a pass coalesce into one follow-up`() = runTest {
        attach()
        val hold = CompletableDeferred<Unit>().also { gate = it }
        manager.requestSync("first")
        settle()
        assertEquals(1, passes)

        repeat(5) { manager.requestSync("during $it") }
        settle()
        assertEquals("nothing runs beside the held pass", 1, passes)

        hold.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, passes)
    }
}
