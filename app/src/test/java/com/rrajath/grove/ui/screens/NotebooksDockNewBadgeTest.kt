package com.rrajath.grove.ui.screens

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import com.rrajath.grove.settings.DockAction
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.newbadge.LocalNewBadges
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewBadgeState
import com.rrajath.grove.ui.newbadge.NewBadges
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The dock's Search dot follows its slot; Lookup's dot never sits on the dock (design D3). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class NotebooksDockNewBadgeTest {

    @get:Rule
    val composeRule = createComposeRule()

    // An update from a very old build: every registered feature is NEW, through the real registry.
    private val allNew = NewBadgeState.from(GroveSettings(newBadgeBaseline = 1))

    private fun setDock(left: DockAction, right: DockAction) {
        composeRule.setContent {
            GroveTheme {
                CompositionLocalProvider(LocalNewBadges provides NewBadges(allNew) {}) {
                    NotebooksDock(left = left, right = right, onCapture = {}, onAction = {})
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun dotTag(anchor: String) = "new_dot_badge:$anchor"

    @Test
    fun `the Search dot sits on the end slot when Search is set there`() {
        setDock(DockAction.AGENDA, DockAction.SEARCH)
        val dot = composeRule.onNodeWithTag(dotTag(NewAnchors.DOCK_SEARCH)).getBoundsInRoot()
        val capture = composeRule.onNodeWithTag("notebooks_capture").getBoundsInRoot()
        val search = composeRule.onNodeWithTag("dock_search").getBoundsInRoot()
        assertTrue("dot is past Capture", dot.left >= capture.right)
        assertTrue("dot is inside the Search button", dot.left >= search.left && dot.right <= search.right)
    }

    @Test
    fun `no Search dot when Search is in neither slot`() {
        setDock(DockAction.AGENDA, DockAction.NEW_NOTEBOOK)
        assertEquals(0, composeRule.onAllNodesWithTag(dotTag(NewAnchors.DOCK_SEARCH)).fetchSemanticsNodes().size)
    }

    @Test
    fun `the Lookup button never carries a NEW dot`() {
        setDock(DockAction.LINKED_NOTES_LOOKUP, DockAction.NEW_NOTEBOOK)
        val dots = composeRule.onAllNodes(
            SemanticsMatcher("any NEW dot") { node ->
                node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("new_dot_badge:") == true
            },
        ).fetchSemanticsNodes()
        assertEquals(0, dots.size)
    }
}
