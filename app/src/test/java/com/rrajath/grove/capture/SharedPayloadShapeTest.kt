package com.rrajath.grove.capture

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [SharedPayload.shape] over the shares real apps send, as (subject, EXTRA_TEXT)
 * pairs fed through [SharedPayload.from], the same entry point the share sheet uses.
 */
class SharedPayloadShapeTest {

    private data class Case(val name: String, val subject: String?, val sharedText: String, val expected: ShareShape)

    private val cases = listOf(
        Case(
            "Chrome page share",
            subject = "Article Title",
            sharedText = "https://example.com/a",
            expected = ShareShape.Link("https://example.com/a", title = "Article Title", passage = null),
        ),
        Case(
            "Chrome highlight with a text fragment",
            subject = "Article Title",
            sharedText = "\"The passage\"\nhttps://example.com/a#:~:text=The%20passage",
            expected = ShareShape.Link(
                "https://example.com/a#:~:text=The%20passage",
                title = "Article Title",
                passage = "The passage",
            ),
        ),
        Case(
            "Highlight with no subject",
            subject = null,
            sharedText = "\"The passage\"\nhttps://example.com/a#:~:text=The%20passage",
            expected = ShareShape.Link("https://example.com/a#:~:text=The%20passage", title = null, passage = "The passage"),
        ),
        Case(
            // Seen on device: Chrome sends its share-sheet preview line, not the page title.
            "Chrome highlight whose subject is a preview line with a web address",
            subject = "Including link: https://en.wikipedia.org/",
            sharedText = "\"The passage\"\nhttps://en.wikipedia.org/wiki/Compost#:~:text=The%20passage",
            expected = ShareShape.Link(
                "https://en.wikipedia.org/wiki/Compost#:~:text=The%20passage",
                title = null,
                passage = "The passage",
            ),
        ),
        Case(
            "A subject with a web address is no subject, so single-line text is the title",
            subject = "See HTTP://example.com",
            sharedText = "Article Title\nhttps://example.com/a",
            expected = ShareShape.Link("https://example.com/a", title = "Article Title", passage = null),
        ),
        Case(
            "A subject that only mentions a domain is still a title",
            subject = "Why example.com went down",
            sharedText = "https://example.com/a",
            expected = ShareShape.Link("https://example.com/a", title = "Why example.com went down", passage = null),
        ),
        Case(
            "Highlight in curly quotes with CRLF line endings",
            subject = "Article Title",
            sharedText = "“Line one\r\nline two”\r\nhttps://example.com/a#:~:text=Line",
            expected = ShareShape.Link(
                "https://example.com/a#:~:text=Line",
                title = "Article Title",
                passage = "Line one\nline two",
            ),
        ),
        Case(
            "Only one pair of wrapping quote marks is removed",
            subject = "Article Title",
            sharedText = "\"\"Scare quotes\"\"\nhttps://example.com/a#:~:text=Scare",
            expected = ShareShape.Link(
                "https://example.com/a#:~:text=Scare",
                title = "Article Title",
                passage = "\"Scare quotes\"",
            ),
        ),
        Case(
            "Unbalanced quote marks are kept",
            subject = "Article Title",
            sharedText = "\"Opening only\nhttps://example.com/a#:~:text=Opening",
            expected = ShareShape.Link("https://example.com/a#:~:text=Opening", title = "Article Title", passage = "\"Opening only"),
        ),
        Case(
            "Text that repeats the subject",
            subject = "Article Title",
            sharedText = "Article Title https://example.com/a",
            expected = ShareShape.Link("https://example.com/a", title = "Article Title", passage = null),
        ),
        Case(
            "Title in the text with no subject",
            subject = null,
            sharedText = "Article Title\nhttps://example.com/a",
            expected = ShareShape.Link("https://example.com/a", title = "Article Title", passage = null),
        ),
        Case(
            "Single line with no subject but a text fragment is a passage",
            subject = null,
            sharedText = "Some words https://example.com/a#:~:text=Some%20words",
            expected = ShareShape.Link("https://example.com/a#:~:text=Some%20words", title = null, passage = "Some words"),
        ),
        Case(
            "Multi-line text with no subject and no fragment is a passage",
            subject = null,
            sharedText = "First line\nsecond line\nhttps://example.com/a",
            expected = ShareShape.Link("https://example.com/a", title = null, passage = "First line\nsecond line"),
        ),
        Case(
            "Text other than the subject with no fragment is a passage",
            subject = "Article Title",
            sharedText = "A comment on it https://example.com/a",
            expected = ShareShape.Link("https://example.com/a", title = "Article Title", passage = "A comment on it"),
        ),
        Case(
            "Firefox text-only share of a selection",
            subject = null,
            sharedText = "A sentence selected on a page",
            expected = ShareShape.Text(subject = null, text = "A sentence selected on a page"),
        ),
        Case(
            "Notes app share without a subject",
            subject = null,
            sharedText = "Call Sam\r\nabout the lease",
            expected = ShareShape.Text(subject = null, text = "Call Sam\nabout the lease"),
        ),
        Case(
            "Notes app share with a subject",
            subject = "Groceries",
            sharedText = "oat milk\neggs",
            expected = ShareShape.Text(subject = "Groceries", text = "oat milk\neggs"),
        ),
        Case(
            "Text share whose quote marks are content",
            subject = null,
            sharedText = "\"Quoted on purpose\"",
            expected = ShareShape.Text(subject = null, text = "\"Quoted on purpose\""),
        ),
    )

    @Test
    fun `each share classifies into its shape`() {
        val failures = cases.mapNotNull { case ->
            val actual = SharedPayload.from(case.subject, case.sharedText).shape()
            if (actual == case.expected) null else "${case.name}:\n  expected ${case.expected}\n  actual   $actual"
        }
        assertEquals(failures.joinToString("\n"), emptyList<String>(), failures)
    }

    @Test
    fun `a payload built with text only classifies by its text`() {
        assertEquals(ShareShape.Text(null, "Quick thought"), SharedPayload(text = "Quick thought").shape())
        assertEquals(
            ShareShape.Link("https://example.com", title = "Sent text", passage = null),
            SharedPayload(text = "Sent text", url = "https://example.com").shape(),
        )
    }
}
