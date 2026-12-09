package com.rrajath.grove.ui.components

import com.rrajath.grove.org.InlineTokenizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import kotlin.random.Random

/**
 * [orgInlinePlainText] skips the tokenizer when [hasNoInlineMarkup] says it cannot
 * change the text. The invariant: whenever the shortcut fires, the tokenizer would
 * have returned the text unchanged.
 */
class OrgInlinePlainTextFastPathTest {

    private fun tokenized(text: String) = InlineTokenizer.tokenize(text).joinToString("") { it.text }

    @Test
    fun theShortcutOnlyFiresWhenTheTokenizerWouldChangeNothing() {
        // Markup characters, digits, separators and URL scheme parts, so the random
        // strings hit every token form: links, timestamps, emphasis, phones, bare URLs.
        val alphabet = "ab xyz.:-()\"'*/_~`=+[]<>0123456789 1-833-806-1627 http mailto: tel:"
        val random = Random(42)
        var fired = 0
        repeat(200_000) {
            val text = buildString { repeat(random.nextInt(1, 24)) { append(alphabet[random.nextInt(alphabet.length)]) } }
            if (hasNoInlineMarkup(text)) {
                fired++
                assertEquals(text, tokenized(text))
            }
        }
        check(fired > 1_000) { "the shortcut fired only $fired times; the generator no longer exercises it" }
    }

    @Test
    fun everyFormTheTokenizerRewritesTakesTheSlowPath() {
        listOf(
            "[[target][label]]", "<2026-12-08 Tue>", "*bold*", "/italic/", "_under_",
            "~code~", "`code`", "=verb=", "+strike+", "call 833-806-1627", "(833) 806-1627",
        ).forEach { text ->
            assertFalse(text, hasNoInlineMarkup(text))
            assertEquals(text, tokenized(text), orgInlinePlainText(text))
        }
    }

    @Test
    fun plainTitlesComeBackAsTheyAre() {
        listOf("Task 12", "Pay rent", "Standup: team sync", "see example.com", "ship 1.2.3", "").forEach {
            assertEquals(it, orgInlinePlainText(it))
        }
    }
}
