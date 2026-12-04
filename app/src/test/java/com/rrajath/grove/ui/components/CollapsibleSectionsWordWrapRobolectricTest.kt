package com.rrajath.grove.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, qualifiers = "w384dp-h832dp")
class CollapsibleSectionsWordWrapRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val longLine = "alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma ".repeat(8)

    private val hasHorizontalScroll = SemanticsMatcher("has horizontal scroll") { node ->
        val range = node.config.getOrElseNullable(SemanticsProperties.HorizontalScrollAxisRange) { null }
        range != null && range.maxValue() > 0f
    }

    @Test
    fun `blockWordWraps enables wrap only for QUOTE and COMMENT blocks`() {
        assertTrue(blockWordWraps("QUOTE"))
        assertTrue(blockWordWraps("quote"))
        assertTrue(blockWordWraps("COMMENT"))
        assertTrue(blockWordWraps("comment"))

        // Non-wrapping block kinds and default
        for (kind in listOf("SRC", "EXAMPLE", "VERSE", "CENTER", "EXPORT", "LATEX", "CUSTOM", "NOTE")) {
            assertFalse("$kind should not wrap", blockWordWraps(kind))
        }

        // Standalone #+KEYWORD: runs never wrap, even if the keyword name matches a wrapping block kind
        assertFalse(blockWordWraps("KEYWORDS", keywordRun = true))
        assertFalse(blockWordWraps("CAPTION", keywordRun = true))
        assertFalse(blockWordWraps("COMMENT", keywordRun = true))
        assertFalse(blockWordWraps("QUOTE", keywordRun = true))
    }

    @Test
    fun `QUOTE block wraps instead of scrolling horizontally`() {
        composeRule.setContent {
            GroveTheme {
                Box(Modifier.width(200.dp)) {
                    CollapsibleBlockSection(
                        label = "QUOTE",
                        trailingLabel = null,
                        affiliated = emptyList(),
                        contentLines = listOf(longLine),
                        expanded = true,
                        onToggle = {},
                    )
                }
            }
        }

        assertTrue(composeRule.onAllNodes(hasHorizontalScroll).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `COMMENT block wraps instead of scrolling horizontally`() {
        composeRule.setContent {
            GroveTheme {
                Box(Modifier.width(200.dp)) {
                    CollapsibleBlockSection(
                        label = "COMMENT",
                        trailingLabel = null,
                        affiliated = emptyList(),
                        contentLines = listOf(longLine),
                        expanded = true,
                        onToggle = {},
                    )
                }
            }
        }

        assertTrue(composeRule.onAllNodes(hasHorizontalScroll).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `SRC block does not wrap and scrolls horizontally`() {
        composeRule.setContent {
            GroveTheme {
                Box(Modifier.width(200.dp)) {
                    CollapsibleBlockSection(
                        label = "SRC",
                        trailingLabel = "kotlin",
                        affiliated = emptyList(),
                        contentLines = listOf(longLine),
                        expanded = true,
                        onToggle = {},
                    )
                }
            }
        }

        composeRule.onNode(hasHorizontalScroll).assertExists()
    }

    @Test
    fun `unknown custom block defaults to horizontal scroll`() {
        composeRule.setContent {
            GroveTheme {
                Box(Modifier.width(200.dp)) {
                    CollapsibleBlockSection(
                        label = "CUSTOM",
                        trailingLabel = null,
                        affiliated = emptyList(),
                        contentLines = listOf(longLine),
                        expanded = true,
                        onToggle = {},
                    )
                }
            }
        }

        composeRule.onNode(hasHorizontalScroll).assertExists()
    }

    @Test
    fun `standalone keyword run scrolls horizontally even if named COMMENT`() {
        composeRule.setContent {
            GroveTheme {
                Box(Modifier.width(200.dp)) {
                    CollapsibleBlockSection(
                        label = "COMMENT",
                        trailingLabel = null,
                        affiliated = emptyList(),
                        contentLines = listOf("#+COMMENT: $longLine"),
                        expanded = true,
                        onToggle = {},
                        wordWrap = blockWordWraps("COMMENT", keywordRun = true),
                    )
                }
            }
        }

        composeRule.onNode(hasHorizontalScroll).assertExists()
    }

    @Test
    fun `PROPERTIES and PREFACE kv sections scroll horizontally`() {
        composeRule.setContent {
            GroveTheme {
                Box(Modifier.width(200.dp)) {
                    CollapsibleKvSection(
                        label = ":PROPERTIES:",
                        entries = listOf(":DESCRIPTION:" to longLine),
                        expanded = true,
                        onToggle = {},
                    )
                }
            }
        }

        composeRule.onNode(hasHorizontalScroll).assertExists()
    }

    @Test
    fun `LOGBOOK section scrolls horizontally`() {
        composeRule.setContent {
            GroveTheme {
                Box(Modifier.width(200.dp)) {
                    CollapsibleLogSection(
                        label = ":LOGBOOK:",
                        lines = listOf("- Note taken on [2026-11-28 Sat 16:00] \\\\ $longLine"),
                        expanded = true,
                        onToggle = {},
                    )
                }
            }
        }

        composeRule.onNode(hasHorizontalScroll).assertExists()
    }
}
