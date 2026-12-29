package com.rrajath.grove.ui.support

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertTrue
import java.time.LocalDate

private fun inDialog(matcher: SemanticsMatcher) = matcher and hasAnyAncestor(isDialog())

/**
 * Drives the open Dates screen the way a user does: SCHEDULED today, DEADLINE
 * tomorrow, one ACTIVE event tomorrow, then "Apply dates". Pair it with
 * [assertAllThreeDatesSaved] on the file the screen's host wrote. Every host
 * listed in `PlanningDatesHosts` has a test that does exactly this.
 */
fun ComposeTestRule.pickAllThreeDates() {
    pickDate("SCHEDULED", "Today ·")
    pickDate("DEADLINE", "Tomorrow ·")
    pickDate("ACTIVE", "Tomorrow ·")
    applyDates()
}

/** Opens [tab] on the Dates screen and taps the preset chip starting with [preset]. */
fun ComposeTestRule.pickDate(tab: String, preset: String) {
    onNode(inDialog(hasText(tab))).performScrollTo().performClick()
    waitForIdle()
    onNode(inDialog(hasText(preset, substring = true))).performScrollTo().performClick()
    waitForIdle()
}

fun ComposeTestRule.applyDates() {
    onNode(inDialog(hasText("Apply dates"))).performClick()
    waitForIdle()
}

/** Whether [text] has every date [pickAllThreeDates] picked; poll on it while the host's write runs. */
fun hasAllThreeDates(text: String?, today: LocalDate = LocalDate.now()): Boolean =
    text != null && missingDates(text, today).isEmpty()

/** Asserts on the saved file, so a host that drops part of the picked dates fails by name. */
fun assertAllThreeDatesSaved(text: String, today: LocalDate = LocalDate.now()) {
    val missing = missingDates(text, today)
    assertTrue("the host dropped $missing from the picked dates:\n$text", missing.isEmpty())
}

private fun missingDates(text: String, today: LocalDate): List<String> {
    val tomorrow = today.plusDays(1)
    return buildList {
        if ("SCHEDULED: <$today" !in text) add("SCHEDULED")
        if ("DEADLINE: <$tomorrow" !in text) add("DEADLINE")
        if (text.lines().none { it.trim().startsWith("<$tomorrow") }) add("ACTIVE")
    }
}
