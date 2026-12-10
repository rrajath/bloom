package com.rrajath.grove.ui.agenda

import com.rrajath.grove.data.PlannedNoteRow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [plannedSnapshots], the planned-notes flow behind the list Agenda and the
 * calendar. Room re-emits `plannedNotes()` on every write to `notes`, so a
 * sync is hundreds of emissions, each mapped to a full [NotesSnapshot].
 * A 2k-file sync with the Calendar tab open ran the app out of memory when
 * the shared flow buffered up to 64 of them behind slow subscribers
 * (perf session A, 2026-12-09).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlannedSnapshotsTest {

    private fun row(line: Int, title: String = "Task $line") = PlannedNoteRow(
        fileName = "cal.org", lineIndex = line, title = title, keyword = "TODO", priority = null,
        tags = "", inheritedTags = "", scheduled = "<2026-12-10 Thu>", deadline = null, closed = null,
        activeTimestamps = null, createdAt = null, isDone = false, lastModified = 0L,
    )

    @Test
    fun `an emission equal to the last one maps nothing and emits nothing`() = runTest {
        val rows = MutableSharedFlow<List<PlannedNoteRow>>(extraBufferCapacity = 16)
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val snapshots = plannedSnapshots(rows, StandardTestDispatcher(testScheduler), scope)
        val seen = mutableListOf<Long>()
        scope.launch { snapshots.collect { seen += it.version } }
        advanceUntilIdle()

        rows.emit(listOf(row(1), row(2)))
        advanceUntilIdle()
        // A reindex that touched no planned heading: Room emits an equal list.
        rows.emit(listOf(row(1), row(2)))
        advanceUntilIdle()
        rows.emit(listOf(row(1), row(2), row(3)))
        advanceUntilIdle()

        scope.cancel()
        assertEquals(listOf(1L, 2L), seen)
    }

    @Test
    fun `a subscriber that falls behind gets only the newest snapshot`() = runTest {
        val rows = MutableSharedFlow<List<PlannedNoteRow>>(extraBufferCapacity = 64)
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val snapshots = plannedSnapshots(rows, StandardTestDispatcher(testScheduler), scope)
        val gate = CompletableDeferred<Unit>()
        val seen = mutableListOf<Int>()
        scope.launch {
            snapshots.collect {
                seen += it.notes.size
                // Busy on the first snapshot (a calendar projection, a list rebuild) while a sync runs on.
                if (seen.size == 1) gate.await()
            }
        }
        advanceUntilIdle()

        rows.emit(listOf(row(1)))
        advanceUntilIdle()
        for (n in 2..10) {
            rows.emit((1..n).map { row(it) })
            advanceUntilIdle()
        }
        gate.complete(Unit)
        advanceUntilIdle()

        // Snapshots 2..9 were dropped, not queued: only the first and the latest were ever held for it.
        scope.cancel()
        assertEquals(listOf(1, 10), seen)
    }
}
