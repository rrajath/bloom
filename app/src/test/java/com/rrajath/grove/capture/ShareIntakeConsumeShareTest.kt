package com.rrajath.grove.capture

import com.rrajath.grove.testing.localVaults
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.launch
import com.rrajath.grove.testing.support.assertWaitsForVaultLock
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import com.rrajath.grove.org.NotePlacement
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * [ShareIntake.consumeShare] end to end over fakes: settings gate, target file
 * creation, title lookup, heading routing, ID allocation, reindex and the
 * message shown to the user. The pure note rules ([ShareIntake.composeNote],
 * [ShareIntake.place]) have their own coverage in [ShareIntakeTest].
 * Robolectric only for string resources.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class ShareIntakeConsumeShareTest {

    private val context = ApplicationProvider.getApplicationContext<TestGroveApplication>()
    private val store = FakeFileStore(mapOf("notes.org" to "#+TITLE: Notes\n* Inbox\n** Old\n* Later\n"))
    private val sync = FakeSyncTrigger()
    private val messages = mutableListOf<String>()
    private val fetchedUrls = mutableListOf<String>()

    private fun deps(
        settings: GroveSettings,
        title: String? = "Fetched title",
        vault: Vault = Vault(store),
    ) = ShareIntake.Deps(
        settings = FakeSettingsRepository(settings),
        vault = MutableStateFlow(vault),
        sync = sync,
        context = context,
        newOrgId = { "fixed-id" },
        fetchTitle = { url -> fetchedUrls += url; title },
        notify = { messages += it },
        now = { LocalDateTime.of(2026, 11, 24, 9, 30) },
    )

    private val configured = GroveSettings(
        vaults = localVaults("content://vault/tree"),
        shareTargetFile = "notes",
        addCreatedToNewNotes = false,
    )

    @Test
    fun `without a vault nothing is written and the user is told to pick a folder`() = runTest {
        ShareIntake.consumeShare(deps(GroveSettings(vaults = emptyList())), SharedPayload(text = "Hi"))

        assertEquals(
            listOf(context.getString(R.string.share_no_vault, context.getString(R.string.app_name))),
            messages,
        )
        assertTrue(sync.reindexCalls.isEmpty())
        assertEquals("#+TITLE: Notes\n* Inbox\n** Old\n* Later\n", store.read("notes.org"))
    }

    @Test
    fun `short text lands as a heading at the bottom of the target file and reindexes it`() = runTest {
        ShareIntake.consumeShare(deps(configured), SharedPayload(text = "Quick thought"))

        val text = store.read("notes.org")
        assertTrue(text, text.trimEnd().endsWith("* Quick thought"))
        assertEquals(listOf(FakeSyncTrigger.ReindexCall("notes.org", text, "shared note")), sync.reindexCalls)
        assertEquals(listOf(context.getString(R.string.share_saved_to, "notes")), messages)
    }

    @Test
    fun `a missing target file is created first`() = runTest {
        ShareIntake.consumeShare(
            deps(configured.copy(shareTargetFile = "fresh")),
            SharedPayload(text = "First"),
        )

        assertTrue(store.read("fresh.org").contains("* First"))
        assertEquals(listOf(context.getString(R.string.share_saved_to, "fresh")), messages)
    }

    private val original = "#+TITLE: Notes\n* Inbox\n** Old\n* Later\n"

    /** Shares through the same entry point as the share sheet, then returns what was appended to notes.org. */
    private suspend fun shareAndReadAppended(settings: GroveSettings, subject: String?, sharedText: String): String {
        ShareIntake.consumeShare(deps(settings), SharedPayload.from(subject, sharedText))
        val text = store.read("notes.org")
        assertTrue(text, text.startsWith(original))
        return text.removePrefix(original)
    }

    @Test
    fun `a subject is the link description with no title fetch`() = runTest {
        val appended = shareAndReadAppended(configured, "Article Title", "https://example.com/a")

        assertEquals(emptyList<String>(), fetchedUrls)
        assertEquals("* [[https://example.com/a][Article Title]]\n", appended)
    }

    @Test
    fun `with no subject the page title is fetched once`() = runTest {
        val appended = shareAndReadAppended(configured, null, "https://example.com/a")

        assertEquals(listOf("https://example.com/a"), fetchedUrls)
        assertEquals("* [[https://example.com/a][Fetched title]]\n", appended)
    }

    @Test
    fun `a brand-only subject on a short link is fetched once`() = runTest {
        val appended = shareAndReadAppended(configured, "YouTube", "https://youtu.be/abc")

        assertEquals(listOf("https://youtu.be/abc"), fetchedUrls)
        assertEquals("* [[https://youtu.be/abc][Fetched title]]\n", appended)
    }

    @Test
    fun `a title carried in the text needs no fetch`() = runTest {
        val appended = shareAndReadAppended(configured, null, "Article Title\nhttps://example.com/a")

        assertEquals(emptyList<String>(), fetchedUrls)
        assertEquals("* [[https://example.com/a][Article Title]]\n", appended)
    }

    @Test
    fun `with title fetching off there is no fetch and the url describes a bare link`() = runTest {
        val appended = shareAndReadAppended(configured.copy(fetchSharedLinkTitles = false), null, "https://example.com/a")

        assertEquals(emptyList<String>(), fetchedUrls)
        assertEquals("* [[https://example.com/a][https://example.com/a]]\n", appended)
    }

    @Test
    fun `a failed fetch falls back to the url`() = runTest {
        ShareIntake.consumeShare(deps(configured, title = null), SharedPayload.from(null, "https://example.com/a"))

        assertEquals(listOf("https://example.com/a"), fetchedUrls)
        assertEquals(original + "* [[https://example.com/a][https://example.com/a]]\n", store.read("notes.org"))
    }

    @Test
    fun `a highlight lands as the link heading plus a quote block`() = runTest {
        val url = "https://example.com/a#:~:text=The%20passage"
        val appended = shareAndReadAppended(configured, "Article Title", "\"The passage\"\n$url")

        assertEquals(emptyList<String>(), fetchedUrls)
        assertEquals("* [[$url][Article Title]]\n#+begin_quote\nThe passage\n#+end_quote\n", appended)
    }

    @Test
    fun `a chrome highlight with a preview-line subject fetches the page title`() = runTest {
        val url = "https://en.wikipedia.org/wiki/Compost#:~:text=The%20passage"
        val appended = shareAndReadAppended(configured, "Including link: https://en.wikipedia.org/", "\"The passage\"\n$url")

        assertEquals(listOf(url), fetchedUrls)
        assertEquals("* [[$url][Fetched title]]\n#+begin_quote\nThe passage\n#+end_quote\n", appended)
    }

    @Test
    fun `multi-line text lands as a heading with plain body lines`() = runTest {
        val appended = shareAndReadAppended(configured, null, "Call Sam\nabout the lease")

        assertEquals(emptyList<String>(), fetchedUrls)
        assertEquals("* Call Sam\nabout the lease\n", appended)
    }

    @Test
    fun `a heading target files the note under it at the configured placement`() = runTest {
        ShareIntake.consumeShare(
            deps(configured.copy(shareTargetHeadingPath = "Inbox", shareInsertPlacement = NotePlacement.TOP)),
            SharedPayload(text = "New first child"),
        )

        val lines = store.read("notes.org").lines()
        assertEquals("** New first child", lines[lines.indexOf("* Inbox") + 1])
        assertEquals(listOf(context.getString(R.string.share_saved_to, "notes › Inbox")), messages)
    }

    @Test
    fun `a missing heading falls back to the file and says so`() = runTest {
        ShareIntake.consumeShare(
            deps(configured.copy(shareTargetHeadingPath = "Gone")),
            SharedPayload(text = "Still saved"),
        )

        assertTrue(store.read("notes.org").trimEnd().endsWith("* Still saved"))
        assertEquals(listOf(context.getString(R.string.share_heading_not_found, "Gone", "notes")), messages)
    }

    @Test
    fun `ID and CREATED come from the injected allocator and clock only when enabled`() = runTest {
        ShareIntake.consumeShare(
            deps(configured.copy(addIdToNewNotes = true, addCreatedToNewNotes = true)),
            SharedPayload(text = "Stamped"),
        )
        val stamped = store.read("notes.org")
        assertTrue(stamped, stamped.contains(":ID:") && stamped.contains("fixed-id"))
        assertTrue(stamped, stamped.contains("2026-11-24"))

        ShareIntake.consumeShare(deps(configured), SharedPayload(text = "Plain"))
        val plainTail = store.read("notes.org").substringAfter("* Plain")
        assertFalse(plainTail, plainTail.contains(":PROPERTIES:"))
    }

    @Test
    fun `consumeShare waits for the vault write lock`() = runTest {
        val vault = Vault(store, parseDispatcher = StandardTestDispatcher(testScheduler))

        assertWaitsForVaultLock(vault, { store.snapshot() }) {
            launch { ShareIntake.consumeShare(deps(configured, vault = vault), SharedPayload(text = "Locked share")) }
        }

        assertTrue(store.read("notes.org").contains("* Locked share"))
    }
}
