package com.rrajath.grove.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun `invariant - estimated size equals the step-by-step search for pixel-rounded linear widths`() {
        var cases = 0
        for (pxPerSp in listOf(3.0, 7.3, 12.5, 19.9, 31.0, 47.7, 63.2, 88.8)) {
            for (maxWidth in 0..1400 step 7) {
                val widthAt = { sp: Float -> kotlin.math.ceil(pxPerSp * sp - 1e-9).toInt() }
                var measured = 0
                val estimated = estimatedFittingFontSize(17f, 13f, 0.5f, maxWidth) { measured++; widthAt(it) }
                val stepped = largestFittingFontSize(17f, 13f, 0.5f) { widthAt(it) <= maxWidth }
                assertEquals("pxPerSp=$pxPerSp maxWidth=$maxWidth", stepped, estimated)
                assertTrue("at most three measurements, was $measured", measured <= 3)
                cases++
            }
        }
        assertTrue(cases > 1000)
    }

    @Test
    fun `a title that shrinks or wraps costs two measurements in the common case`() {
        var measured = 0
        // About 36 px per sp: a 60-character name in a 520 px bar.
        val size = estimatedFittingFontSize(17f, 13f, 0.5f, maxWidth = 520) { measured++; kotlin.math.ceil(36.4 * it).toInt() }
        assertEquals(14f, size)
        assertEquals(2, measured)
        measured = 0
        assertNull(estimatedFittingFontSize(17f, 13f, 0.5f, maxWidth = 300) { measured++; kotlin.math.ceil(36.4 * it).toInt() })
        assertEquals(1, measured)
    }

    @Test
    fun `an estimate that overflows falls back to stepping down`() {
        // Wider than linear below 17 sp: the estimate overflows, the step-down still finds the answer.
        val widthAt = { sp: Float -> if (sp < 17f) (40 * sp + 30).toInt() else (40 * sp).toInt() }
        val stepped = largestFittingFontSize(17f, 13f, 0.5f) { widthAt(it) <= 600 }
        assertEquals(stepped, estimatedFittingFontSize(17f, 13f, 0.5f, 600, widthAt))
    }
}
