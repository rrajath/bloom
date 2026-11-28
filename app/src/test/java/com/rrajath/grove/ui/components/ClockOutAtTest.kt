package com.rrajath.grove.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class ClockOutAtTest {

    private val start = LocalDateTime.parse("2026-11-27T18:00")
    private val now = LocalDateTime.parse("2026-11-28T09:30")

    @Test
    fun `a time on a picked later day stops the clock there`() {
        assertEquals(
            LocalDateTime.parse("2026-11-27T23:15"),
            clockOutAt(start, LocalDate.parse("2026-11-27"), LocalTime.of(23, 15), now),
        )
        assertEquals(
            LocalDateTime.parse("2026-11-28T08:00"),
            clockOutAt(start, LocalDate.parse("2026-11-28"), LocalTime.of(8, 0), now),
        )
    }

    @Test
    fun `a time before the start is kept at the start`() {
        assertEquals(start, clockOutAt(start, LocalDate.parse("2026-11-27"), LocalTime.of(17, 0), now))
    }

    @Test
    fun `a time after now is kept at now`() {
        assertEquals(now, clockOutAt(start, LocalDate.parse("2026-11-28"), LocalTime.of(10, 0), now))
    }
}
