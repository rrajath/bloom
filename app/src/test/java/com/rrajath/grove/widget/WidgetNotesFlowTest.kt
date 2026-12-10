package com.rrajath.grove.widget

import com.rrajath.grove.data.PlannedNoteRow
import com.rrajath.grove.testing.TestGroveApplication
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [widgetNotesFlow]: however many widget sessions and sizes collect it, an index
 * change is one upstream query and one mapping (PERFORMANCE_AUDIT_2026-12-09 #1, #4).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class WidgetNotesFlowTest {

    /** Four calendar widgets composed at two sizes each, as a phone launcher reports them. */
    private val collectors = 8

    @Test
    fun `every collector shares one query and one mapping per change, and an equal re-read maps nothing`() = runTest {
        val index = MutableSharedFlow<List<PlannedNoteRow>>(replay = 1)
        var queries = 0
        val rows = flow {
            queries++
            emitAll(index)
        }
        val shared = widgetNotesFlow(rows, backgroundScope, StandardTestDispatcher(testScheduler))
        val seen = List(collectors) { mutableListOf<WidgetNotes>() }
        seen.forEach { into -> backgroundScope.launch { shared.collect { into += it } } }
        runCurrent()

        val first = CalendarWidgetFixtures.rows
        index.emit(first)
        runCurrent()
        // Room re-reads after an unrelated write: equal rows, a new list.
        index.emit(first.toList())
        runCurrent()
        val second = CalendarWidgetFixtures.budgetRows
        index.emit(second)
        runCurrent()

        assertEquals(1, queries)
        seen.forEach { assertEquals(2, it.size) }
        // One WidgetNotes per change, the same instance in every collector: mapped once.
        seen.forEach { assertSame(seen[0][0], it[0]); assertSame(seen[0][1], it[1]) }
        assertEquals(first, seen[0][0].rows)
        assertEquals(second.size, seen[0][1].metas.size)
    }

    @Test
    fun `a session started after a change gets the current notes without a new query`() = runTest {
        val index = MutableSharedFlow<List<PlannedNoteRow>>(replay = 1)
        var queries = 0
        val shared = widgetNotesFlow(flow { queries++; emitAll(index) }, backgroundScope, StandardTestDispatcher(testScheduler))
        val early = mutableListOf<WidgetNotes>()
        backgroundScope.launch { shared.collect { early += it } }
        index.emit(CalendarWidgetFixtures.rows)
        runCurrent()

        val late = mutableListOf<WidgetNotes>()
        backgroundScope.launch { shared.collect { late += it } }
        runCurrent()

        assertEquals(1, queries)
        assertSame(early.single(), late.single())
    }
}
