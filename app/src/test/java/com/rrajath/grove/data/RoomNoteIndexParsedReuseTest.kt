package com.rrajath.grove.data

import android.app.Application
import androidx.room.RoomRawQuery
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.support.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [RoomNoteIndex.indexNotebook] with a caller's parse (the clock write path):
 * the index always reflects the text it was given, so a parse of other text
 * or made with other keywords is not trusted.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RoomNoteIndexParsedReuseTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val db = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val keywords = OrgKeywords.parse("TODO WAIT | DONE")
    private val index = RoomNoteIndex(db, { keywords })

    @After
    fun tearDown() = db.close()

    private suspend fun indexWith(text: String, parsed: com.rrajath.grove.org.OrgDocument?) =
        index.indexNotebook("a.org", "1:1", text, 1L, null, parsed = parsed)

    private suspend fun rows(): List<Pair<String, String?>> =
        db.indexDao()
            .notesMatching(RoomRawQuery("SELECT * FROM notes WHERE fileName = 'a.org' AND lineIndex >= 0 ORDER BY lineIndex"))
            .map { it.title to it.keyword }

    @Test
    fun `the given text is indexed whichever parse comes with it`() = runTest {
        val text = "* WAIT Current\n"
        val expected = listOf("Current" to "WAIT")

        indexWith(text, OrgParser.parse(text, keywords))
        assertEquals(expected, rows())

        // A parse of older text is ignored.
        indexWith(text, OrgParser.parse("* TODO Stale\n", keywords))
        assertEquals(expected, rows())

        // A parse with other keywords (WAIT unknown) is ignored too.
        indexWith(text, OrgParser.parse(text, OrgKeywords.DEFAULT))
        assertEquals(expected, rows())
    }
}
