package com.rrajath.grove.data

import android.app.Application
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.testing.support.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [NoteEntity.clockedMinutes]: the closed mode-line clock total, computed at
 * index time, reaches the planned-note projection (the Agenda's logged total).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RoomNoteIndexClockedMinutesTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val db = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)

    private val vault = """
        * TODO Parent
        SCHEDULED: <2026-11-27 Fri>
        :LOGBOOK:
        CLOCK: [2026-11-25 Wed 09:00]--[2026-11-25 Wed 10:00] =>  1:00
        :END:
        ** TODO Child
        SCHEDULED: <2026-11-28 Sat>
        :LOGBOOK:
        CLOCK: [2026-11-26 Thu 09:00]--[2026-11-26 Thu 09:20] =>  0:20
        :END:
        * TODO Running
        SCHEDULED: <2026-11-27 Fri>
        :LOGBOOK:
        CLOCK: [2026-11-27 Fri 08:00]
        CLOCK: [2026-11-24 Tue 08:00]--[2026-11-24 Tue 08:45] =>  0:45
        :END:
        * TODO Never clocked
        SCHEDULED: <2026-11-27 Fri>
    """.trimIndent() + "\n"

    private val store = FakeFileStore(mapOf("tasks.org" to vault))

    @After
    fun tearDown() = db.close()

    @Test
    fun `closed subtree minutes are indexed and the running session is not`() = runTest {
        TestVaultSeeder.index(db, store)

        val planned = db.indexDao().plannedNotes().first().associateBy { it.title }

        // The parent's mode-line total covers its child, like Emacs'.
        assertEquals(80, planned["Parent"]!!.clockedMinutes)
        assertEquals(20, planned["Child"]!!.clockedMinutes)
        // Only the closed 45 minutes: the open clock's session ticks in the UI.
        assertEquals(45, planned["Running"]!!.clockedMinutes)
        assertEquals(0, planned["Never clocked"]!!.clockedMinutes)
        assertEquals(80, planned["Parent"]!!.toNoteMeta().clockedMinutes)
    }
}
