package com.rrajath.grove.reminders

import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.data.ReminderEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class ReminderClockInTest {

    private fun reminder(isTask: Boolean = true, file: String = "work.org", title: String = "Write report") =
        ReminderEntity(
            key = "k",
            fileName = file,
            headingPath = title,
            headingTitle = title,
            headingLevel = 1,
            planningType = PlanningType.SCHEDULED.storageKey,
            triggerAtMillis = 0L,
            notificationId = 1,
            isTask = isTask,
        )

    private fun clock(file: String = "home.org", title: String = "Something else") =
        RunningClock(ClockId(file, LocalDateTime.of(2026, 11, 28, 9, 5)), 3, title, "TODO")

    @Test
    fun `a task with no clock running clocks in from the notification`() {
        assertEquals(ReminderClockIn.DIRECT, reminderClockIn(reminder(), emptyList()))
    }

    @Test
    fun `a task with another clock running opens Bloom for the switch dialog`() {
        assertEquals(ReminderClockIn.OPEN, reminderClockIn(reminder(), listOf(clock())))
    }

    @Test
    fun `a task already holding the running clock gets no Clock in`() {
        assertEquals(ReminderClockIn.HIDDEN, reminderClockIn(reminder(), listOf(clock("work.org", "Write report"))))
    }

    @Test
    fun `the same title in another file is a different heading`() {
        assertEquals(ReminderClockIn.OPEN, reminderClockIn(reminder(), listOf(clock("home.org", "Write report"))))
    }

    @Test
    fun `events get no Clock in`() {
        assertEquals(ReminderClockIn.HIDDEN, reminderClockIn(reminder(isTask = false), emptyList()))
        assertEquals(ReminderClockIn.HIDDEN, reminderClockIn(reminder(isTask = false), listOf(clock())))
    }
}
