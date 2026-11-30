package com.rrajath.grove.clock

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class ClockNotificationContentTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val start = LocalDateTime.of(2026, 11, 28, 9, 5)
    private val clock = RunningClock(ClockId("work/report.org", start), 4, "Write *report*", "TODO")

    private fun content(prior: Int = 0, others: Int = 0, today: LocalDate = start.toLocalDate()) =
        clockNotificationContent(context, clock, prior, others, today, is24Hour = true, zone = ZoneOffset.UTC)

    @Test
    fun `the chronometer counts the session, from the clock's start`() {
        val expected = start.toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals(expected, content().chronometerBase)
        assertEquals(expected, content(prior = 75).chronometerBase)
    }

    @Test
    fun `the title is the heading as plain text`() {
        assertEquals("Write report", content().title)
    }

    @Test
    fun `no time logged before shows only the start`() {
        assertEquals("Clocked in since 09:05", content().text)
    }

    @Test
    fun `time logged before shows next to the start`() {
        assertEquals("1:15 logged · since 09:05", content(prior = 75).text)
    }

    @Test
    fun `a start on another day carries its date`() {
        assertEquals("Clocked in since Nov 28, 09:05", content(today = start.toLocalDate().plusDays(1)).text)
    }

    @Test
    fun `other open clocks are counted`() {
        assertEquals("1:15 logged · since 09:05 · 2 other open clocks", content(prior = 75, others = 2).text)
    }
}
