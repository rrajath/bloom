package com.rrajath.grove.ui.dailies

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** The Dailies forward pill reads "Today" when its target is today, and a date otherwise. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class DateNavPillsRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val nov8 = LocalDate.of(2026, 11, 8)
    private val today = LocalDate.of(2026, 12, 15)

    private fun nav(next: LocalDate, nextIsToday: Boolean) = DailiesNavState(
        date = nov8, fileName = "daily/2026-11-08.org", exists = true, isToday = false,
        nextDate = next, nextIsToday = nextIsToday, previousDate = LocalDate.of(2026, 11, 4),
        existingDates = emptySet(),
    )

    @Test
    fun forwardPillToTodayReadsTodayAndOpensToday() {
        var opened: LocalDate? = null
        composeRule.setGroveContent {
            Box(Modifier.fillMaxSize()) { DateNavPills(nav(today, nextIsToday = true)) { opened = it } }
        }
        composeRule.onNodeWithText("Today ›").assertIsDisplayed().performClick()
        assertEquals(today, opened)
        composeRule.onNodeWithText("Tue 15", substring = true).assertDoesNotExist()
    }

    @Test
    fun forwardPillToAnotherDayShowsItsDate() {
        composeRule.setGroveContent {
            Box(Modifier.fillMaxSize()) { DateNavPills(nav(LocalDate.of(2026, 11, 9), nextIsToday = false)) {} }
        }
        composeRule.onNodeWithText("Mon 9", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Today", substring = true).assertDoesNotExist()
    }
}
