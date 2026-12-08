package com.rrajath.grove.ui.agenda

import com.rrajath.grove.ui.agenda.calendar.AllDayLabel
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

/** [fitCount]: the most pills that fit, reserving the "+N more" line whenever some are left out. */
class CalendarFitCountTest {

    @Test
    fun allFitWithoutAMoreLine() = assertEquals(3, fitCount(listOf(10f, 10f, 10f), available = 34f, gap = 2f, moreHeight = 8f))

    @Test
    fun aMoreLineIsReservedWhenSomeAreLeftOut() =
        // Two pills (22) fit alone, but leave no room for "+N more" (22 + 2 + 8 = 32 > 30): one pill and the line.
        assertEquals(1, fitCount(listOf(10f, 10f, 10f), available = 30f, gap = 2f, moreHeight = 8f))

    @Test
    fun busyDayShowsTwoAndMore() =
        assertEquals(2, fitCount(List(5) { 12f }, available = 12f * 2 + 2f + 2f + 9f, gap = 2f, moreHeight = 9f))

    @Test
    fun noRoomMeansZero() = assertEquals(0, fitCount(listOf(17f, 17f, 17f), available = 8f, gap = 2.5f, moreHeight = 12f))

    @Test
    fun emptyDayIsZero() = assertEquals(0, fitCount(emptyList(), available = 100f, gap = 2f, moreHeight = 8f))

    @Test
    fun lastPillNeedsNoMoreLine() =
        // One pill fits exactly; with nothing left over it needs no "+N more".
        assertEquals(1, fitCount(listOf(20f), available = 20f, gap = 2f, moreHeight = 8f))

    /**
     * The lazy form a Month cell calls measures pills only until the cell is
     * full (a busy day holds dozens), and agrees with the list form everywhere.
     */
    @Test
    fun lazyFitMeasuresOnlyUntilFullAndAgreesWithTheList() {
        val heights = List(70) { 10f + (it % 3) * 7f }
        var asked = 0
        val lazy = fitCount(heights.size, available = 60f, gap = 2f, moreHeight = 8f) { asked++; heights[it] }
        assertEquals(fitCount(heights, available = 60f, gap = 2f, moreHeight = 8f), lazy)
        assertTrue("measured $asked of 70 pills", asked <= lazy + 2)

        for (available in 0..400 step 7) {
            for (n in 0..12) {
                val h = heights.take(n)
                assertEquals(
                    "n=$n available=$available",
                    fitCount(h, available.toFloat(), 2.5f, 9f),
                    fitCount(n, available.toFloat(), 2.5f, 9f) { h[it] },
                )
            }
        }
    }

    /** A pill's height reserves a time line exactly when [pillTime] gives it one. */
    @Test
    fun hasPillTimeAgreesWithPillTime() {
        val labels = listOf(
            AllDayLabel.None,
            AllDayLabel.StartOnly(LocalTime.of(9, 0)),
            AllDayLabel.EndOnly(LocalTime.of(17, 0)),
        )
        for (start in listOf(null, LocalTime.of(8, 30))) for (label in labels) {
            val e = CalendarEntry("a.org", 1, "T", CalendarKind.SCHEDULED, false, false, start, null, label)
            assertEquals("start=$start label=$label", pillTime(e, is24Hour = true) != null, hasPillTime(e))
        }
    }
}
