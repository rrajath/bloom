package com.rrajath.grove.reminders

import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.data.ReminderEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class ReminderClockInRefreshTest {

    private fun reminder(id: Int, title: String) = ReminderEntity(
        key = "k$id",
        fileName = "work.org",
        headingPath = title,
        headingTitle = title,
        headingLevel = 1,
        planningType = PlanningType.SCHEDULED.storageKey,
        triggerAtMillis = 0L,
        notificationId = id,
        isTask = true,
    )

    private fun clock(title: String) = RunningClock(ClockId("work.org", LocalDateTime.of(2026, 11, 28, 9, 5)), 3, title, "TODO")

    private val taskA = reminder(1, "Task A")
    private val taskB = reminder(2, "Task B")
    private val gone = reminder(3, "Task C")

    @Test
    fun `a reminder whose Clock in changed is re-posted, others are left alone`() = runTest {
        val running = MutableStateFlow(listOf(clock("Task A")))
        val reposted = mutableListOf<Pair<String, List<String>>>()
        val refresh = ReminderClockInRefresh(
            running = running,
            shownIds = { setOf(1, 2) },
            reminders = { listOf(taskA, taskB, gone) },
            repost = { r, clocks -> reposted += r.headingTitle to clocks.map { it.title } },
        )
        val job = launch { refresh.follow() }
        advanceUntilIdle()
        assertEquals("nothing on the first look", emptyList<Any>(), reposted)

        // Switched to Task B from Bloom, after Task B's reminder offered "open Bloom".
        running.value = listOf(clock("Task B"))
        advanceUntilIdle()
        // Task A: HIDDEN -> OPEN; Task B: OPEN -> HIDDEN; Task C isn't showing.
        assertEquals(
            listOf("Task A" to listOf("Task B"), "Task B" to listOf("Task B")),
            reposted,
        )

        reposted.clear()
        running.value = emptyList()
        advanceUntilIdle()
        // Task A: OPEN -> DIRECT; Task B: HIDDEN -> DIRECT.
        assertEquals(listOf("Task A", "Task B"), reposted.map { it.first })
        job.cancel()
    }

    @Test
    fun `no reminders showing, nothing to do`() = runTest {
        val reposted = mutableListOf<ReminderEntity>()
        val refresh = ReminderClockInRefresh(
            running = MutableStateFlow(emptyList()),
            shownIds = { emptySet() },
            reminders = { error("not read when nothing shows") },
            repost = { r, _ -> reposted += r },
        )
        refresh.refresh(emptyList(), listOf(clock("Task A")))
        assertEquals(emptyList<ReminderEntity>(), reposted)
    }
}
