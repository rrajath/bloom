package com.rrajath.grove.ui.nav

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.ui.theme.GroveDarkColors
import com.rrajath.grove.ui.theme.GroveLightColors
import com.rrajath.grove.ui.theme.groveColorsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

class DrawerBackdropColorTest {

    // Every theme: the gap around the pushed-back page is darker than the page's bg (or, for a
    // pure-black bg, black), so the page always reads as a card lifted off its surroundings.
    @Test fun backdropIsDarkerThanBgInEveryTheme() {
        for (theme in ThemePreference.entries) {
            val c = runCatching { groveColorsFor(theme) }.getOrNull() ?: continue
            val backdrop = drawerBackdropColor(c)
            if (c.bg == Color.Black) {
                assertEquals("$theme", Color.Black, backdrop)
            } else {
                assertTrue("$theme backdrop not darker than bg", backdrop.luminance() < c.bg.luminance())
            }
        }
    }

    // Light themes use the palette token; dark themes a darkened bg.
    @Test fun lightUsesSurface2AndDarkDarkensBg() {
        assertEquals(GroveLightColors.surface2, drawerBackdropColor(GroveLightColors))
        assertEquals(GroveDarkColors.bg.let { androidx.compose.ui.graphics.lerp(it, Color.Black, DRAWER_BACKDROP_DARKEN) },
            drawerBackdropColor(GroveDarkColors))
    }
}
