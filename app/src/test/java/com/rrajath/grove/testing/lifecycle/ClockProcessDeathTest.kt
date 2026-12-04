package com.rrajath.grove.testing.lifecycle

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.ClockStartSeconds
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * M5: a running clock is in the file (and Room rebuilds from it), but its exact
 * clock-in second lives only on this device. A new process must still count
 * the live timer (Read chip, notification, widget) from that second, not from
 * the minute stamp: a fresh [ClockStartSeconds] over the same preferences is
 * what the app builds after a kill.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ClockProcessDeathTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val stamp = LocalDateTime.of(2026, 11, 30, 11, 31)
    private val exact = stamp.withSecond(45)

    @Test
    fun `a new process counts a running clock from its exact second`() {
        val id = ClockId("work/projects.org", stamp)
        ClockStartSeconds(ClockStartSeconds.PrefsStore(context)).record(id, exact)

        val revived = ClockStartSeconds(ClockStartSeconds.PrefsStore(context))

        assertEquals(exact, revived.displayStart(stamp, "work/projects.org"))
    }

    @Test
    fun `a cold start's first prune, before the index has rows, keeps today's clock`() {
        val id = ClockId("inbox.org", stamp)
        ClockStartSeconds(ClockStartSeconds.PrefsStore(context)).record(id, exact)

        // After a schema bump the index starts empty, so the first running-rows
        // emission names no clocks at all.
        val revived = ClockStartSeconds(ClockStartSeconds.PrefsStore(context))
        revived.prune(running = emptyList(), now = stamp.plusHours(3))

        assertEquals(exact, ClockStartSeconds(ClockStartSeconds.PrefsStore(context)).displayStart(stamp, "inbox.org"))
    }
}
