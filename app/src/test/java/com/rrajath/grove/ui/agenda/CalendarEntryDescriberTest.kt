package com.rrajath.grove.ui.agenda

import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalTime
import java.util.Locale
import kotlin.random.Random

/**
 * [CalendarEntryDescriber] replaced `getString(id, args)` per entry with templates
 * filled by [fillTemplate]. The invariant: every entry reads exactly as before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class)
class CalendarEntryDescriberTest {

    private val res = ApplicationProvider.getApplicationContext<android.app.Application>().resources

    /** The pre-describer implementation, kept as the oracle. */
    private fun viaGetString(entry: CalendarEntry, time: String?): String {
        val title = entry.plainTitle
        var text = when (entry.kind) {
            CalendarKind.SCHEDULED -> res.getString(R.string.agenda_calendar_entry_scheduled, title)
            CalendarKind.DEADLINE -> res.getString(R.string.agenda_calendar_entry_deadline, title)
            CalendarKind.ACTIVE -> res.getString(R.string.agenda_calendar_entry_active, title)
        }
        if (time != null) text = res.getString(R.string.agenda_calendar_entry_with_time, text, time)
        if (entry.isDone) text = res.getString(R.string.agenda_calendar_entry_done, text)
        if (entry.isRepeat) text = res.getString(R.string.agenda_calendar_entry_repeat, text)
        return text
    }

    @Test
    fun everyKindAndFlagReadsExactlyAsGetStringDid() {
        val titles = listOf("Pay rent", "50% off *sale*", "Call [[https://x.org][the bank]]", "%1\$s literal", "", "שלום")
        for (kind in CalendarKind.entries) for (done in listOf(false, true)) for (repeat in listOf(false, true)) {
            for (time in listOf(null, "9:00 AM", "14:00–15:30")) for (title in titles) {
                val e = CalendarEntry("a.org", 3, title, kind, done, repeat, LocalTime.NOON, null)
                assertEquals(viaGetString(e, time), calendarEntryDescription(res, e, time))
            }
        }
    }

    @Test
    fun fillTemplateMatchesStringFormat() {
        val random = Random(7)
        val pieces = listOf("%1\$s", "%2\$s", "%%", "a", " ", ",", "$", "1", "s", "Ünï")
        repeat(20_000) {
            val template = buildString { repeat(random.nextInt(0, 8)) { append(pieces[random.nextInt(pieces.size)]) } }
            val args = arrayOf("x%y", "\$1 z")
            assertEquals(template, String.format(Locale.ROOT, template, *args), fillTemplate(template, *args))
        }
        // Conversions it does not handle itself still come out as String.format's.
        assertEquals(String.format("%s and %1\$s", "a"), fillTemplate("%s and %1\$s", "a"))
    }

    @Test
    fun aLocaleChangeRebuildsTheTemplates() {
        val first = CalendarEntryDescriber.of(res)
        assertSame(first, CalendarEntryDescriber.of(res))
        val config = Configuration(res.configuration).apply { setLocale(Locale.FRENCH) }
        @Suppress("DEPRECATION") res.updateConfiguration(config, res.displayMetrics)
        try {
            assertNotSame(first, CalendarEntryDescriber.of(res))
        } finally {
            @Suppress("DEPRECATION") res.updateConfiguration(Configuration(res.configuration).apply { setLocale(Locale.US) }, res.displayMetrics)
        }
    }
}
