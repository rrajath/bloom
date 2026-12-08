package com.rrajath.grove.ui.agenda

import org.junit.Assert.assertEquals
import org.junit.Test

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
}
