package com.rrajath.grove.widget

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Clock in/out widget picks its arrangement from the launcher's size. */
class ClockWidgetLayoutTest {

    @Test
    fun `the default 2x1 tile is one compact row`() {
        assertEquals(ClockWidgetLayout(tall = false, wide = false), ClockWidgetLayout.of(ClockWidget.COMPACT))
    }

    @Test
    fun `a wider one-row tile has room for the title`() {
        assertEquals(ClockWidgetLayout(tall = false, wide = true), ClockWidgetLayout.of(DpSize(300.dp, 57.dp)))
    }

    @Test
    fun `two cells tall gives two rows, labeled when wide`() {
        assertEquals(ClockWidgetLayout(tall = true, wide = false), ClockWidgetLayout.of(DpSize(150.dp, 120.dp)))
        assertEquals(ClockWidgetLayout(tall = true, wide = true), ClockWidgetLayout.of(DpSize(260.dp, 130.dp)))
    }

    @Test
    fun `every responsive size maps to its own layout`() {
        val layouts = listOf(ClockWidget.COMPACT, ClockWidget.COMPACT_WIDE, ClockWidget.TALL, ClockWidget.TALL_WIDE)
            .map(ClockWidgetLayout::of)
        assertEquals(4, layouts.toSet().size)
    }
}
