package com.rrajath.grove.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FitOrWrapTitleTest {

    private fun show(s: String) = s.replace('​', '|')

    @Test
    fun `break opportunities sit after dash underscore slash space and before dot`() {
        assertEquals("2026-|q4_|plan|.org", show(wrapFriendlyFileName("2026-q4_plan.org")))
        assertEquals("work/|ideas/|app|.org", show(wrapFriendlyFileName("work/ideas/app.org")))
        assertEquals("my |notes|.org", show(wrapFriendlyFileName("my notes.org")))
    }

    @Test
    fun `invariant - stripping the breaks gives back the original name`() {
        for (name in listOf("a-b_c/d e.f.org", ".hidden.org", "trailing-", "-lead", "a-.org", "plain", "")) {
            assertEquals(name, wrapFriendlyFileName(name).replace("​", ""))
        }
    }

    @Test
    fun `no break at the very start or end and never doubled`() {
        assertEquals(".hidden|.org", show(wrapFriendlyFileName(".hidden.org")))
        assertEquals("trailing-", show(wrapFriendlyFileName("trailing-")))
        assertEquals("a-|.org", show(wrapFriendlyFileName("a-.org")))
    }

    @Test
    fun `largest fitting size steps down and returns null below the floor`() {
        assertEquals(17f, largestFittingFontSize(17f, 13f, 0.5f) { true })
        assertEquals(15f, largestFittingFontSize(17f, 13f, 0.5f) { it <= 15f })
        assertEquals(13f, largestFittingFontSize(17f, 13f, 0.5f) { it <= 13f })
        assertNull(largestFittingFontSize(17f, 13f, 0.5f) { it < 13f })
    }
}
