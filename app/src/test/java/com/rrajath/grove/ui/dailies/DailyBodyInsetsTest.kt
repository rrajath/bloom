package com.rrajath.grove.ui.dailies

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.components.LinkedReferencesBar
import com.rrajath.grove.ui.support.setGroveContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * RR-324: the Dailies body sat a nav-bar height above the backlinks bar, so content
 * (an image's rounded bottom corners) was clipped short of the bar. The body must
 * end flush with the bar's top, and still clear the nav bar when the bar is hidden.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class DailyBodyInsetsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val navBarPx = 63

    private fun render(showBar: Boolean) {
        composeRule.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(composeRule.activity.window, false) }
        composeRule.setGroveContent {
            // Same Scaffold shape as DailyNoteScreen: no content insets, the bar as bottomBar.
            Scaffold(
                contentWindowInsets = WindowInsets(0),
                bottomBar = { if (showBar) LinkedReferencesBar(linkedCount = 2, unlinkedCount = 1, onClick = {}) },
            ) { padding ->
                Box(Modifier.fillMaxSize().dailyBodyInsets(padding).testTag("body"))
            }
        }
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBarPx))
                .setVisible(WindowInsetsCompat.Type.navigationBars(), true)
                .build()
            ViewCompat.dispatchApplyWindowInsets(composeRule.activity.window.decorView, insets)
        }
        composeRule.waitForIdle()
    }

    private fun bodyBottomPx() =
        composeRule.onNodeWithTag("body").fetchSemanticsNode().boundsInRoot.bottom

    @Test
    fun bodyEndsFlushWithTheBacklinksBar() {
        render(showBar = true)
        val barTop = composeRule.onNodeWithTag("linked_refs_bar", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.top
        assertEquals(barTop, bodyBottomPx(), 0.5f)
    }

    @Test
    fun bodyStillClearsTheNavBarWhenTheBarIsHidden() {
        render(showBar = false)
        val rootHeight = composeRule.onRoot().fetchSemanticsNode().size.height
        assertEquals((rootHeight - navBarPx).toFloat(), bodyBottomPx(), 0.5f)
    }
}
