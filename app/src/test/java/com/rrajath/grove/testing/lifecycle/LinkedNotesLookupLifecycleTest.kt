package com.rrajath.grove.testing.lifecycle

import com.rrajath.grove.linkednotes.DataStoreLinkedNotesLookupStore
import com.rrajath.grove.linkednotes.LinkedNotesLookupStore
import com.rrajath.grove.linkednotes.LookupPrefs
import com.rrajath.grove.linkednotes.LookupSection
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.vault.LinkedNotesLookupViewModel
import com.rrajath.grove.ui.vault.LookupTestRig
import com.rrajath.grove.ui.vault.LookupUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Linked Notes Lookup holds live state (Recent, collapsed sections): it must survive
 * process death, and the sheet's first real frame must already show it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class LinkedNotesLookupLifecycleTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val prefs = IsolatedPreferencesDataStore()
    private val rig = LookupTestRig(main.dispatcher, main.appDispatchers)

    @After
    fun tearDown() {
        rig.close()
        prefs.close()
    }

    /**
     * Every distinct state [vm] shows, sampled after each idle step from its first
     * subscription until [done] (the screen's collectAsStateWithLifecycle keeps it live).
     */
    private suspend fun TestScope.statesUntil(vm: LinkedNotesLookupViewModel, done: (LookupUiState) -> Boolean): List<LookupUiState> {
        val seen = mutableListOf(vm.state.value)
        backgroundScope.launch { vm.state.collect {} }
        val deadline = System.currentTimeMillis() + 5_000
        while (true) {
            advanceUntilIdle()
            vm.state.value.let { if (it != seen.last()) seen += it }
            if (done(seen.last())) return seen
            check(System.currentTimeMillis() < deadline) { "timed out: $seen" }
            Thread.sleep(10)
        }
    }

    private fun LookupUiState.recentTitles() =
        (this as? LookupUiState.Ready)?.content?.sections?.firstOrNull { it.section == LookupSection.RECENT }?.rows?.map { it.node.title }

    private fun LookupUiState.dailiesExpanded() =
        (this as? LookupUiState.Ready)?.content?.sections?.firstOrNull { it.section == LookupSection.DAILIES }?.expanded

    @Test
    fun `a pick and a collapse survive process death`() = runTest(main.dispatcher) {
        rig.index()
        val first = rig.vm(DataStoreLinkedNotesLookupStore(prefs.store))
        val rows = (statesUntil(first) { it is LookupUiState.Ready }.last() as LookupUiState.Ready).content
            .sections.flatMap { it.rows }.associateBy { it.node.id }
        first.open(rows.getValue("h-priors"))
        first.toggleSection(LookupSection.DAILIES)
        statesUntil(first) { it.dailiesExpanded() == false }

        // Process death: a fresh ViewModel and store over the same preferences file.
        val fresh = rig.vm(DataStoreLinkedNotesLookupStore(prefs.store))
        val last = statesUntil(fresh) { it is LookupUiState.Ready }.last()
        assertEquals(listOf("Priors"), last.recentTitles())
        assertEquals(false, last.dailiesExpanded())
    }

    @Test
    fun `the first Ready state already has Recent and collapsed sections, never an empty flash`() = runTest(main.dispatcher) {
        rig.index()
        DataStoreLinkedNotesLookupStore(prefs.store).apply {
            recordPick("f-bayes")
            setCollapsed(LookupSection.DAILIES, true)
        }
        // The index is ready at once; the store's first read is held back until released.
        val slow = SlowStore(DataStoreLinkedNotesLookupStore(prefs.store))
        val vm = rig.vm(slow)
        backgroundScope.launch { repeat(20) { advanceUntilIdle(); Thread.sleep(5) }; slow.release.complete(Unit) }

        val states = statesUntil(vm) { it is LookupUiState.Ready }
        assertTrue(states.dropLast(1).all { it == LookupUiState.Loading })
        val firstReady = states.first { it is LookupUiState.Ready }
        assertEquals(listOf("Bayesian stats"), firstReady.recentTitles())
        assertEquals(false, firstReady.dailiesExpanded())
    }

    /** Holds [prefs]' first emission until [release] completes, like a cold DataStore read. */
    private class SlowStore(private val delegate: LinkedNotesLookupStore) : LinkedNotesLookupStore by delegate {
        val release = CompletableDeferred<Unit>()
        override val prefs: Flow<LookupPrefs> = flow {
            release.await()
            emitAll(delegate.prefs)
        }
    }
}
