package com.rrajath.grove.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Test

class DrawerPushBackTest {

    private val width = 900

    @Test fun closedDrawerLeavesPageUntouched() =
        assertEquals(0f, drawerOpenFraction(offset = -width.toFloat(), drawerWidthPx = width), 0f)

    @Test fun openDrawerPushesPageFullyBack() =
        assertEquals(1f, drawerOpenFraction(offset = 0f, drawerWidthPx = width), 0f)

    @Test fun halfwayDragTracksTheFinger() =
        assertEquals(0.5f, drawerOpenFraction(offset = -450f, drawerWidthPx = width), 1e-6f)

    // Before M3 measures the sheet, currentOffset is NaN and the width is still 0: the first
    // frame on launch must show the page at full size, not a NaN-scaled (blank) layer.
    @Test fun unmeasuredDrawerReadsAsClosed() {
        assertEquals(0f, drawerOpenFraction(offset = Float.NaN, drawerWidthPx = width), 0f)
        assertEquals(0f, drawerOpenFraction(offset = 0f, drawerWidthPx = 0), 0f)
    }

    @Test fun overshootIsClamped() {
        assertEquals(1f, drawerOpenFraction(offset = 40f, drawerWidthPx = width), 0f)
        assertEquals(0f, drawerOpenFraction(offset = -1200f, drawerWidthPx = width), 0f)
    }
}
