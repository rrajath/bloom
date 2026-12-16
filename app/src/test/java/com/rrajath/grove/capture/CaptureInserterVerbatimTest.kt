package com.rrajath.grove.capture

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [CaptureInserter.insertVerbatim]: a Dailies capture into a day file that already
 * exists, at the template's Insert at end with its empty lines before / after.
 */
class CaptureInserterVerbatimTest {

    private val head = ":PROPERTIES:\n:ID: X\n:END:\n#+title: 2026-12-15\n"

    // The body a Dailies template like "#+title: %date\n\n* %time %?" leaves after its head.
    private val body = "\n* 10:00 Second"

    @Test
    fun `bottom with no empty lines is exactly appendVerbatim`() {
        val docs = listOf("", "* a", "* a\n", "$head\n* 09:00 First\n", "$head\n* 09:00 First\n\n\n", "intro only\n")
        for (doc in docs) {
            for (entry in listOf(body, "* e", "plain text\nmore\n")) {
                assertEquals(
                    "doc=$doc entry=$entry",
                    CaptureInserter.appendVerbatim(doc, entry),
                    CaptureInserter.insertVerbatim(doc, TargetLocation.BottomOfFile, entry),
                )
            }
        }
    }

    @Test
    fun `top goes before the first heading and moves the template's gap below the entry`() {
        val doc = "$head\n* 09:00 First\n"
        assertEquals(
            "$head\n* 10:00 Second\n\n* 09:00 First\n",
            CaptureInserter.insertVerbatim(doc, TargetLocation.TopOfFile, body).newText,
        )
    }

    @Test
    fun `top with empty lines sets both gaps to exactly N`() {
        val doc = "$head* 09:00 First\n"
        assertEquals(
            "$head\n* 10:00 Second\n\n\n* 09:00 First\n",
            CaptureInserter.insertVerbatim(doc, TargetLocation.TopOfFile, body, emptyLinesBefore = 1, emptyLinesAfter = 2).newText,
        )
    }

    @Test
    fun `bottom with empty lines before replaces the template's own gap`() {
        val doc = "$head\n* 09:00 First\n\n\n\n"
        assertEquals(
            "$head\n* 09:00 First\n\n\n* 10:00 Second\n",
            CaptureInserter.insertVerbatim(doc, TargetLocation.BottomOfFile, body, emptyLinesBefore = 2).newText,
        )
    }

    @Test
    fun `bottom with empty lines after pads the end of the file`() {
        val doc = "$head\n* 09:00 First\n"
        assertEquals(
            "$head\n* 09:00 First\n\n* 10:00 Second\n\n",
            CaptureInserter.insertVerbatim(doc, TargetLocation.BottomOfFile, body, emptyLinesAfter = 1).newText,
        )
    }

    @Test
    fun `removing the insertion puts every day file back`() {
        val docs = listOf("$head\n* 09:00 First\n", "$head* 09:00 First\n\n\n* 09:30 Other\n", "$head\nintro\n", head)
        for (doc in docs) {
            for (location in listOf(TargetLocation.TopOfFile, TargetLocation.BottomOfFile)) {
                for ((before, after) in listOf(0 to 0, 1 to 0, 0 to 1, 2 to 3)) {
                    val ins = CaptureInserter.insertVerbatim(doc, location, body, before, after)
                    assertEquals(
                        "doc=$doc at=$location before=$before after=$after",
                        doc,
                        CaptureInserter.removeInsertion(ins.newText, ins),
                    )
                }
            }
        }
    }
}
