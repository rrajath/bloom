package com.rrajath.grove.ui.agenda

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import com.rrajath.grove.ui.agenda.calendar.CalendarRange
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/**
 * What TalkBack reads for a Month cell: the date (and "today"), the item count,
 * then each entry's kind, plain title, time, done and repeat marks. Pinned so
 * the description can be built lazily (only when accessibility asks) without
 * changing a word of it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class CalendarCellDescriptionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val today = LocalDate.of(2026, 12, 9)
    private val busy = LocalDate.of(2026, 12, 11)

    private fun entry(i: Int, title: String, kind: CalendarKind, start: LocalTime? = null, done: Boolean = false, repeat: Boolean = false) =
        CalendarEntry(
            fileName = "cal.org", lineIndex = i, title = title, kind = kind,
            isDone = done, isRepeat = repeat, start = start, end = start?.plusHours(1),
        )

    private fun description(day: LocalDate, entries: Map<LocalDate, List<CalendarEntry>>): String {
        composeRule.setGroveContent {
            Box(Modifier.size(391.dp, 520.dp)) {
                CalendarMonthGrid(CalendarRange(AgendaCalendarView.MONTH, today, DayOfWeek.SUNDAY), entries, today, is24Hour = true, onOpenDay = {})
            }
        }
        composeRule.waitForIdle()
        return composeRule.onNodeWithTag("calendar_cell_$day", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()
    }

    @Test
    fun aBusyCellReadsItsDateCountAndEveryEntry() {
        val timed = entry(1, "Ship *the* release", CalendarKind.SCHEDULED, start = LocalTime.of(9, 0))
        val entries = listOf(
            timed,
            entry(2, "File taxes", CalendarKind.DEADLINE, done = true),
            entry(3, "Standup", CalendarKind.ACTIVE, repeat = true),
        )
        val time = pillTime(timed, is24Hour = true)

        assertEquals(
            "Friday, December 11, 2026, 3 items, " +
                "Scheduled: Ship the release, $time, " +
                "Deadline: File taxes, done, " +
                "Event: Standup, repeats",
            description(busy, mapOf(busy to entries)),
        )
    }

    @Test
    fun anEmptyTodayCellReadsOnlyItsDate() {
        assertEquals("Wednesday, December 9, 2026, today", description(today, emptyMap()))
    }
}
