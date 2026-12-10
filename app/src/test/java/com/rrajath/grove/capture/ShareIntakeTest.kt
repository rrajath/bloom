package com.rrajath.grove.capture

import com.rrajath.grove.org.BlockScan
import com.rrajath.grove.org.NotePlacement
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.OrgParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareIntakeTest {

    /** What [ShareIntake.consumeShare] does: classify the shared intent's payload, then compose. */
    private fun note(subject: String?, sharedText: String, fetched: String? = null) =
        ShareIntake.composeNote(SharedPayload.from(subject, sharedText).shape(), fetched)

    /** The entry as it lands in the file: heading line plus body lines. */
    private fun ShareIntake.Note.entry() = "* $heading" + (body?.let { "\n$it" } ?: "")

    // --- Link description ---

    @Test
    fun `the sharing app's subject is the link description`() {
        val n = note("Article Title", "https://example.com/a")
        assertEquals("* [[https://example.com/a][Article Title]]", n.entry())
    }

    @Test
    fun `a fetched title is the link description`() {
        assertEquals("[[https://example.com/a][Fetched]]", note(null, "https://example.com/a", fetched = "Fetched").heading)
    }

    @Test
    fun `a blank fetched title falls back to the subject`() {
        assertEquals("[[https://example.com/a][Article Title]]", note("Article Title", "https://example.com/a", fetched = " ").heading)
    }

    @Test
    fun `no subject, no text and no fetched title describe the link with its url`() {
        assertEquals("* [[https://example.com/a][https://example.com/a]]", note(null, "https://example.com/a").entry())
    }

    @Test
    fun `a brand-only subject is not a description, on the site or its short link`() {
        val url = "https://www.youtube.com/watch?v=x"
        assertEquals("[[$url][$url]]", note("YouTube", url).heading)
        assertEquals("[[https://youtu.be/abc][https://youtu.be/abc]]", note("YouTube", "https://youtu.be/abc").heading)
        assertEquals("[[https://amzn.to/xyz][https://amzn.to/xyz]]", note("Amazon", "https://amzn.to/xyz").heading)
    }

    @Test
    fun `a real subject on a short link is the description`() {
        assertEquals(
            "[[https://redd.it/abc][Ask me anything about sourdough]]",
            note("Ask me anything about sourdough", "https://redd.it/abc").heading,
        )
    }

    @Test
    fun `square brackets in the description are neutralised so the link stays valid`() {
        assertEquals(
            "[[https://example.com][Guide (2026) to (things)]]",
            note(null, "https://example.com", fetched = "Guide [2026] to [things]").heading,
        )
    }

    @Test
    fun `text that repeats the subject adds no quote block`() {
        assertEquals("* [[https://example.com/a][Article Title]]", note("Article Title", "Article Title https://example.com/a").entry())
    }

    @Test
    fun `a title carried in the text describes the link with no quote block`() {
        assertEquals("* [[https://example.com/a][Article Title]]", note(null, "Article Title\nhttps://example.com/a").entry())
    }

    // --- Highlighted passage ---

    @Test
    fun `a highlight is the link heading plus the unquoted passage in a quote block`() {
        val n = note("Article Title", "\"The passage\"\nhttps://example.com/a#:~:text=The%20passage")
        assertEquals(
            "* [[https://example.com/a#:~:text=The%20passage][Article Title]]\n#+begin_quote\nThe passage\n#+end_quote",
            n.entry(),
        )
    }

    @Test
    fun `a multi-line passage keeps every line in the block and the heading on one line`() {
        val n = note("Article Title", "\"Line one\nline two\nline three\"\nhttps://example.com/a#:~:text=Line")
        assertEquals("[[https://example.com/a#:~:text=Line][Article Title]]", n.heading)
        assertEquals("#+begin_quote\nLine one\nline two\nline three\n#+end_quote", n.body)
    }

    @Test
    fun `a highlight with no title is described by its url and the passage stays in the block`() {
        val url = "https://example.com/a#:~:text=The%20passage"
        val n = note(null, "\"The passage\"\n$url")
        assertEquals("[[$url][$url]]", n.heading)
        assertEquals("#+begin_quote\nThe passage\n#+end_quote", n.body)
    }

    @Test
    fun `a highlight with a fetched title still keeps its passage`() {
        val n = note(null, "\"The passage\"\nhttps://example.com/a#:~:text=The", fetched = "Fetched")
        assertEquals("[[https://example.com/a#:~:text=The][Fetched]]", n.heading)
        assertEquals("#+begin_quote\nThe passage\n#+end_quote", n.body)
    }

    @Test
    fun `a multi-line subject becomes a one-line description`() {
        assertEquals("[[https://example.com/a][Two lines]]", note("Two\nlines", "https://example.com/a").heading)
    }

    // --- Text without a URL ---

    @Test
    fun `text with a subject is headed by the subject with the text as plain body lines`() {
        assertEquals("* Groceries\noat milk\neggs", note("Groceries", "oat milk\neggs").entry())
    }

    @Test
    fun `multi-line text is headed by its first line with the rest as plain body lines`() {
        assertEquals("* Call Sam\nabout the lease", note(null, "Call Sam\nabout the lease").entry())
    }

    @Test
    fun `a short single line is the heading with no body`() {
        val n = note(null, "Buy oat milk")
        assertEquals("Buy oat milk", n.heading)
        assertNull(n.body)
    }

    @Test
    fun `a single line of exactly the limit is the heading with no body`() {
        val exact = "word ".repeat(16).trim() + "x".repeat(ShareIntake.TEXT_HEADING_LIMIT - 79)
        assertEquals(ShareIntake.TEXT_HEADING_LIMIT, exact.length)
        val n = note(null, exact)
        assertEquals(exact, n.heading)
        assertNull(n.body)
    }

    @Test
    fun `a single line one past the limit is cut to its first eight words`() {
        val over = "word ".repeat(16).trim() + "xx"
        assertEquals(ShareIntake.TEXT_HEADING_LIMIT + 1, over.length)
        val n = note(null, over)
        assertEquals("word word word word word word word word...", n.heading)
        assertEquals(over, n.body)
    }

    @Test
    fun `a long single line is headed by its first eight words and kept whole as the body`() {
        val long = ("The thing about sourdough is that it rewards patience and a warm kitchen, " +
            "more than any recipe, flour or starter you could buy. ").repeat(3).trim()
        assertTrue(long.length > 250)
        val n = note(null, long)
        assertEquals("The thing about sourdough is that it rewards...", n.heading)
        assertEquals(long, n.body)
    }

    @Test
    fun `one very long token is capped at the limit before the ellipsis`() {
        val token = "a".repeat(300)
        val n = note(null, token)
        assertEquals("a".repeat(ShareIntake.TEXT_HEADING_LIMIT) + "...", n.heading)
        assertEquals(token, n.body)
    }

    @Test
    fun `a long single line's heading is the first eight words of a full split, at any length`() {
        // The heading splits only as far as it needs; it must match splitting the whole text.
        val sentence = "one two three four five six seven eight nine ten eleven"
        val texts = listOf(
            "word ".repeat(16).trim() + "xx",
            sentence + " " + "x".repeat(80),
            "eight words only here but each is quite a long one indeed, past the eighty character limit",
            "a\tb  c d e f g h i j k " + "z".repeat(70),
            "tab\tseparated\twords\tthat\tgo\ton\tand\ton\tand\ton " + "y".repeat(40),
            "short short " + "w".repeat(120),
            "lots ".repeat(10_000).trim(),
        )
        texts.forEach { text ->
            assertTrue(text.length > ShareIntake.TEXT_HEADING_LIMIT)
            val expected = text.split(Regex("""\s+""")).take(8).joinToString(" ")
                .take(ShareIntake.TEXT_HEADING_LIMIT).trimEnd() + "..."
            val n = note(null, text)
            assertEquals(text.take(60), expected, n.heading)
            assertEquals(text, n.body)
        }
    }

    @Test
    fun `text without a url is never quoted`() {
        listOf(note(null, "\"Quoted\"\nsecond"), note("S", "line"), note(null, "x ".repeat(100))).forEach {
            assertFalse(it.entry(), it.entry().contains("#+begin_quote"))
        }
    }

    // --- Escaping ---

    @Test
    fun `a star line in a passage is comma-escaped`() {
        val n = note("T", "\"before\n* not a heading\nafter\"\nhttps://example.com/a#:~:text=before")
        assertEquals("#+begin_quote\nbefore\n,* not a heading\nafter\n#+end_quote", n.body)
    }

    @Test
    fun `an end marker in a passage is comma-escaped`() {
        val n = note("T", "\"before\n#+end_quote\nafter\"\nhttps://example.com/a#:~:text=before")
        assertEquals("#+begin_quote\nbefore\n,#+end_quote\nafter\n#+end_quote", n.body)
    }

    @Test
    fun `text bodies are escaped too, deeper stars and indented markers included`() {
        val n = note(null, "Heading\n** sub\n  #+end_src\n*bold* stays\n#+TITLE: x")
        assertEquals(",** sub\n  ,#+end_src\n*bold* stays\n,#+TITLE: x", n.body)
    }

    // --- Invariants ---

    private val anyShares: List<Pair<String?, String>> = listOf(
        null to "x",
        null to "Buy oat milk",
        null to "* looks like a heading",
        null to "#+end_quote",
        null to "line\n* star\n** stars\n#+begin_src\n  #+end_quote",
        null to "a".repeat(500),
        null to "word ".repeat(200),
        null to "\t\tindented first line\n\n\nlast",
        null to "\u201Ccurly\u201D",
        "Subject" to "* body star\n#+end_quote",
        "  " to "only text",
        null to "\"p\n* s\n#+end_quote\"\nhttps://example.com/a#:~:text=p",
        "T" to "x\r\n* y\r\n#+END_QUOTE\nhttps://example.com/b",
        null to "https://example.com/c",
    )

    @Test
    fun `no share ever produces an empty heading`() {
        anyShares.forEach { (subject, text) ->
            val n = note(subject, text)
            assertTrue("empty heading for ${subject to text}", n.heading.isNotBlank())
            assertFalse("multi-line heading for ${subject to text}", n.heading.contains('\n'))
        }
    }

    @Test
    fun `shared bodies never add a heading or close a block early`() {
        anyShares.forEach { (subject, text) ->
            val entry = note(subject, text).entry()
            val doc = OrgParser.parse(entry + "\n")
            assertEquals("extra heading in:\n$entry", 1, doc.headlines.size)
            val ends = entry.lines().count { BlockScan.END.containsMatchIn(it) }
            val opens = entry.lines().count { it == "#+begin_quote" }
            assertEquals("block markers in:\n$entry", opens, ends)
        }
    }

    private val placeDoc = OrgParser.parse(
        "#+TITLE: Inbox\n* Projects\nnotes\n** Reading\n*** Old\n* Later\n"
    )
    private val shared = ShareIntake.Note(heading = "New link", body = null)
    private val noOptions = OrgMutations.NewNoteOptions()

    @Test
    fun `place at the top of the file lands below the preface`() {
        val placed = ShareIntake.place(placeDoc, emptyList(), NotePlacement.TOP, shared, noOptions)
        assertTrue(placed.headingFound)
        assertEquals("#+TITLE: Inbox\n* New link\n* Projects\n", placed.text.substringBefore("notes"))
    }

    @Test
    fun `place at the bottom of the file appends a top-level heading`() {
        val placed = ShareIntake.place(placeDoc, emptyList(), NotePlacement.BOTTOM, shared, noOptions)
        assertTrue(placed.text.endsWith("* Later\n* New link\n"))
    }

    @Test
    fun `place under a heading at the top makes the first subheading`() {
        val placed = ShareIntake.place(placeDoc, listOf("Projects", "Reading"), NotePlacement.TOP, shared, noOptions)
        assertTrue(placed.headingFound)
        assertTrue(placed.text.contains("** Reading\n*** New link\n*** Old\n"))
    }

    @Test
    fun `place under a heading at the bottom makes the last subheading`() {
        val placed = ShareIntake.place(placeDoc, listOf("Projects"), NotePlacement.BOTTOM, shared, noOptions)
        assertTrue(placed.text.contains("*** Old\n** New link\n* Later\n"))
    }

    @Test
    fun `a missing heading falls back to the file at the chosen placement`() {
        val placed = ShareIntake.place(placeDoc, listOf("Gone"), NotePlacement.TOP, shared, noOptions)
        assertFalse(placed.headingFound)
        assertTrue(placed.text.startsWith("#+TITLE: Inbox\n* New link\n* Projects\n"))
    }
}
