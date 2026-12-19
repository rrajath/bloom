package com.rrajath.grove.linkednotes

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.SettingsSerialization
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Recent and collapsed state for the Linked Notes Lookup sheet (`linked-notes-lookup` spec, design D5). */
class LinkedNotesLookupStoreTest {

    private val isolated = IsolatedPreferencesDataStore()

    @After
    fun tearDown() = isolated.close()

    private fun prefsOf(store: LinkedNotesLookupStore) = runBlocking { withTimeout(5_000) { store.prefs.first() } }

    @Test
    fun `picking again moves to the top`() = runBlocking {
        val store = DataStoreLinkedNotesLookupStore(isolated.store)
        listOf("C", "B", "A").forEach { store.recordPick(it) }
        assertEquals(listOf("A", "B", "C"), prefsOf(store).recent)
        store.recordPick("C")
        assertEquals(listOf("C", "A", "B"), prefsOf(store).recent)
    }

    @Test
    fun `a new pick past ten drops the oldest`() = runBlocking {
        val store = DataStoreLinkedNotesLookupStore(isolated.store)
        (1..10).forEach { store.recordPick("n$it") }
        store.recordPick("new")
        val recent = prefsOf(store).recent
        assertEquals(10, recent.size)
        assertEquals("new", recent.first())
        assertFalse("n1" in recent)
    }

    @Test
    fun `invariant - any pick sequence keeps Recent deduplicated, capped and newest first`() {
        val random = java.util.Random(7)
        var recent = emptyList<String>()
        repeat(500) {
            val id = "id${random.nextInt(25)}"
            recent = pushRecent(recent, id)
            assertEquals(id, recent.first())
            assertEquals(recent.size, recent.toSet().size)
            assert(recent.size <= LinkedNotesLookupStore.RECENT_LIMIT)
        }
    }

    @Test
    fun `removing and collapsing persist for a fresh store over the same file`() = runBlocking {
        DataStoreLinkedNotesLookupStore(isolated.store).apply {
            recordPick("A"); recordPick("B")
            removeRecent("A")
            setCollapsed(LookupSection.DAILIES, true)
            setCollapsed(LookupSection.FOLDER, true)
            setCollapsed(LookupSection.FOLDER, false)
        }
        val fresh = prefsOf(DataStoreLinkedNotesLookupStore(isolated.store))
        assertEquals(listOf("B"), fresh.recent)
        assertEquals(setOf(LookupSection.DAILIES), fresh.collapsed)
    }

    @Test
    fun `two racing picks both land`() = runBlocking {
        // Both callers are held at the store until each has arrived, so they overlap for
        // sure; a read-then-write implementation would lose one of the two picks here.
        val gated = GatedDataStore(isolated.store, parties = 2)
        val store = DataStoreLinkedNotesLookupStore(gated)
        withTimeout(5_000) {
            listOf("A", "B").map { id -> async(Dispatchers.IO) { store.recordPick(id) } }.awaitAll()
        }
        gated.open()
        assertEquals(setOf("A", "B"), prefsOf(store).recent.toSet())
    }

    @Test
    fun `settings export carries neither Recent nor collapsed state`() {
        val json = SettingsSerialization.export(GroveSettings())
        listOf("recent_ids", "collapsed_sections", "linkedNotesLookup", "lookupRecent").forEach {
            assertFalse(it, json.contains(it, ignoreCase = true))
        }
    }

    /**
     * Holds the first [parties] callers of either `data` or `updateData` until all have
     * arrived, then lets everyone through. [open] releases the gate for later reads.
     */
    private class GatedDataStore(private val delegate: DataStore<Preferences>, private val parties: Int) : DataStore<Preferences> {
        private val arrived = AtomicInteger()
        private val gate = CompletableDeferred<Unit>()

        private suspend fun pass() {
            if (gate.isCompleted) return
            if (arrived.incrementAndGet() >= parties) gate.complete(Unit)
            gate.await()
        }

        fun open() {
            gate.complete(Unit)
        }

        override val data: Flow<Preferences> = flow {
            pass()
            emitAll(delegate.data)
        }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            pass()
            return delegate.updateData(transform)
        }
    }
}
