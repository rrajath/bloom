package com.rrajath.grove.ui.dailies

import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.ui.vault.DocumentUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * RR-315: the Dailies backlinks bar (and its sheet) follow [currentDailyDocument]. Moving
 * from a past daily to a day with no file leaves that past day's parse in the
 * DocumentViewModel, and the bar must not keep showing the past day's backlinks.
 */
class CurrentDailyDocumentTest {

    private val yesterday = LocalDate.of(2026, 12, 14)
    private val today = LocalDate.of(2026, 12, 15)

    private val yesterdayDoc = DocumentUiState.Loaded(
        fileName = "daily/2026-12-14.org",
        document = OrgParser.parse(":PROPERTIES:\n:ID: abc-123\n:END:\n#+title: 2026-12-14\n* Notes\n"),
    )

    private fun nav(date: LocalDate, exists: Boolean) = DailiesNavState(
        date = date, fileName = "daily/$date.org", exists = exists, isToday = date == today,
        nextDate = date.plusDays(1), nextIsToday = date.plusDays(1) == today, previousDate = date.minusDays(1),
        existingDates = setOf(yesterday),
    )

    @Test
    fun previousDaysDocumentIsNotUsedForANonexistentToday() {
        assertNull(currentDailyDocument(yesterdayDoc, nav(today, exists = false)))
    }

    @Test
    fun previousDaysDocumentIsNotUsedForAnotherExistingDay() {
        assertNull(currentDailyDocument(yesterdayDoc, nav(today, exists = true)))
    }

    @Test
    fun shownDaysOwnDocumentIsUsed() {
        val doc = currentDailyDocument(yesterdayDoc, nav(yesterday, exists = true))
        assertEquals(yesterdayDoc, doc)
        assertEquals("abc-123", doc?.document?.fileId)
    }

    @Test
    fun aBufferParseForADayNotYetSavedIsNotUsed() {
        // Read mode over an unsaved new day shows its buffer under the day's own file
        // name; there is no file yet, so there are no backlinks to show.
        val buffered = yesterdayDoc.copy(fileName = "daily/$today.org")
        assertNull(currentDailyDocument(buffered, nav(today, exists = false)))
    }

    @Test
    fun noNavStateMeansNoDocument() {
        assertNull(currentDailyDocument(yesterdayDoc, null))
        assertNull(currentDailyDocument(DocumentUiState.Loading, nav(yesterday, exists = true)))
    }
}
