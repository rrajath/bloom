package com.rrajath.grove.capture

import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.OrgParser

/**
 * The head of a Roam node or Dailies file text: its file-level `:PROPERTIES:` drawer and
 * `#+KEY:` preamble lines. A capture into a file that already exists appends only what
 * follows the head; the Dailies screen starts an empty day from the head alone.
 */
object RoamHead {

    /** [text] split into its head and everything after it (lines, without the joining newline). */
    fun split(text: String, keywords: OrgKeywords = OrgKeywords.DEFAULT): Pair<String, String> {
        val doc = OrgParser.parse(text, keywords)
        val drawerEnd = OrgMutations.fileDrawerRange(doc)?.last ?: -1
        val prefaceEnd = OrgMutations.prefaceRange(doc)?.last ?: -1
        val headLineCount = maxOf(drawerEnd, prefaceEnd) + 1
        val lines = doc.lines
        return lines.take(headLineCount).joinToString("\n") to lines.drop(headLineCount).joinToString("\n")
    }
}
