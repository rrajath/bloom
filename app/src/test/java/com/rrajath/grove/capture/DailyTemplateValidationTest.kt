package com.rrajath.grove.capture

import com.rrajath.grove.R
import com.rrajath.grove.ui.util.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Dailies file name pattern rules (spec "Dailies file name pattern rules"), checked
 * through [TemplateValidator.validate], the call the template list and editor make.
 */
class DailyTemplateValidationTest {

    private fun daily(pattern: String) = CaptureTemplate(
        id = "d1",
        name = "Journal",
        targetFile = "",
        location = TargetLocation.BottomOfFile,
        template = "",
        kind = TemplateKind.DAILY,
        filenamePattern = pattern,
        newFileTemplate = "#+title: %date\n\n* %time %?",
    )

    private fun patternError(pattern: String): Int? =
        (TemplateValidator.validate(daily(pattern)).filenamePatternError as UiText.Res?)?.id

    @Test
    fun `a full date pattern is valid`() {
        val issues = TemplateValidator.validate(daily("%<%Y-%m-%d>"))
        assertFalse(issues.hasErrors)
        assertNull(patternError("%<%Y%m%d>"))
        assertNull(patternError("journal-%<%Y>-%<%m>-%<%d>"))
    }

    @Test
    fun `a pattern without a day is rejected`() {
        assertEquals(R.string.filename_error_daily_needs_date, patternError("%<%Y-%m>"))
        assertTrue(TemplateValidator.validate(daily("%<%Y-%m>")).hasErrors)
    }

    @Test
    fun `date tokens outside a strftime block don't count`() {
        assertEquals(R.string.filename_error_daily_needs_date, patternError("%Y-%m-%d"))
    }

    @Test
    fun `a pattern with a slug is rejected`() {
        assertEquals(R.string.filename_error_daily_no_slug, patternError("%<%Y-%m-%d>-%(slug)"))
    }

    @Test
    fun `a pattern with a time is rejected`() {
        assertEquals(R.string.filename_error_daily_no_time, patternError("%<%Y-%m-%d-%H>"))
        assertEquals(R.string.filename_error_daily_no_time, patternError("%<%Y-%m-%d>-%<%M%S>"))
    }

    @Test
    fun `the generic pattern rules still apply`() {
        assertEquals(R.string.filename_error_enter_pattern, patternError("  "))
        assertEquals(R.string.filename_error_pattern_illegal_chars, patternError("%<%Y-%m-%d>/x"))
    }

    @Test
    fun `a Roam node pattern may still use a slug and a time`() {
        val roam = daily("%<%Y%m%d%H%M%S>-%(slug)").copy(kind = TemplateKind.ROAM_NODE)
        assertFalse(TemplateValidator.validate(roam).hasErrors)
    }
}
