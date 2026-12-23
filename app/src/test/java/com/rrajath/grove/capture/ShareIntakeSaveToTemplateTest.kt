package com.rrajath.grove.capture

import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.testing.support.assertWaitsForVaultLock
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * [ShareIntake.saveToTemplate], the share sheet's one-tap save, over a fake
 * vault. Every assertion is on stored bytes: the template's target and the
 * Settings › Sharing default, which a template save must never touch.
 * Robolectric only for string resources.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class ShareIntakeSaveToTemplateTest {

    private val context = ApplicationProvider.getApplicationContext<TestGroveApplication>()
    private val notesOriginal = "#+TITLE: Notes\n* Inbox\n"
    private val bookmarksOriginal = "#+TITLE: Bookmarks\n* Older link\n"
    private val store = FakeFileStore(mapOf("notes.org" to notesOriginal, "bookmarks.org" to bookmarksOriginal))
    private val sync = FakeSyncTrigger()
    private val messages = mutableListOf<String>()
    private val payload = SharedPayload(text = "A good read", url = "https://example.com/a")

    private fun deps(
        vault: Vault = Vault(store),
        readClipboard: suspend () -> String = { error("clipboard must not be read") },
    ) = ShareIntake.Deps(
        settings = FakeSettingsRepository(
            GroveSettings(vaults = localVaults("content://vault/tree"), shareTargetFile = "notes", fetchSharedLinkTitles = true),
        ),
        vault = MutableStateFlow(vault),
        sync = sync,
        context = context,
        newOrgId = { "new-id" },
        fetchTitle = { error("a template save must not fetch the page title") },
        notify = { messages += it },
        now = { LocalDateTime.of(2026, 12, 7, 9, 30) },
        readClipboard = readClipboard,
        cpu = UnconfinedTestDispatcher(),
    )

    private fun template(body: String, location: TargetLocation = TargetLocation.BottomOfFile) = CaptureTemplate(
        id = "bookmark",
        name = "Bookmark",
        targetFile = "bookmarks.org",
        location = location,
        template = body,
    )

    @Test
    fun `the target gains exactly the expanded entry and the default target is untouched`() = runTest {
        val saved = ShareIntake.saveToTemplate(deps(), template("* [[%shared_url][%shared_text]] :link:"), payload)

        assertEquals(
            bookmarksOriginal + "* [[https://example.com/a][A good read]] :link:\n",
            store.read("bookmarks.org"),
        )
        assertEquals(notesOriginal, store.read("notes.org"))
        assertEquals(
            ShareIntake.SavedEntry(
                "bookmarks.org", 2, "[[https://example.com/a][A good read]]", null,
                entryText = "* [[https://example.com/a][A good read]] :link:",
            ),
            saved,
        )
        assertEquals(listOf("bookmarks.org"), sync.reindexCalls.map { it.fileName })
    }

    @Test
    fun `a template's empty lines land in the stored file around the entry`() = runTest {
        val spaced = template("* [[%shared_url][%shared_text]]").copy(emptyLinesBefore = 1, emptyLinesAfter = 1)
        val saved = ShareIntake.saveToTemplate(deps(), spaced, payload)

        assertEquals(
            bookmarksOriginal + "\n* [[https://example.com/a][A good read]]\n\n",
            store.read("bookmarks.org"),
        )
        // The saved entry still points at the new heading, not the empty line above it.
        assertEquals(3, saved?.lineIndex)
    }

    @Test
    fun `the clipboard is read only for a template that uses it`() = runTest {
        ShareIntake.saveToTemplate(
            deps(readClipboard = { "clip text" }),
            template("* %shared_url\n%clipboard"),
            payload,
        )

        assertEquals(bookmarksOriginal + "* https://example.com/a\nclip text\n", store.read("bookmarks.org"))
    }

    @Test
    fun `a template with an ID gets one and the saved entry carries it`() = runTest {
        val saved = ShareIntake.saveToTemplate(
            deps(),
            template("* %shared_text\n:PROPERTIES:\n:ID: %id\n:END:"),
            payload,
        )

        assertEquals(
            bookmarksOriginal + "* A good read\n:PROPERTIES:\n:ID: new-id\n:END:\n",
            store.read("bookmarks.org"),
        )
        assertEquals("new-id", saved?.id)
    }

    @Test
    fun `a missing target heading writes nothing and tells the user`() = runTest {
        val saved = ShareIntake.saveToTemplate(
            deps(),
            template("* %shared_text", TargetLocation.UnderHeading("No such heading")),
            payload,
        )

        assertNull(saved)
        assertEquals(bookmarksOriginal, store.read("bookmarks.org"))
        assertEquals(1, messages.size)
    }

    @Test
    fun `an external change between expansion and write survives and the entry is added once`() = runTest {
        val external = "#+TITLE: Bookmarks\n* Synced from the laptop\n* Older link\n"
        // The clipboard read is part of expansion, before the write takes the vault lock:
        // a sync landing there is exactly the window under test.
        val saved = ShareIntake.saveToTemplate(
            deps(readClipboard = { store.write("bookmarks.org", external); "" }),
            template("* %shared_text%clipboard"),
            payload,
        )

        val text = store.read("bookmarks.org")
        assertEquals(external + "* A good read\n", text)
        assertEquals(1, text.windowed("A good read".length).count { it == "A good read" })
        assertEquals(3, saved?.lineIndex)
    }

    @Test
    fun `the write waits for the vault write lock`() = runTest {
        val vault = Vault(store, parseDispatcher = StandardTestDispatcher(testScheduler))

        assertWaitsForVaultLock(vault, { store.snapshot() }) {
            launch { ShareIntake.saveToTemplate(deps(vault = vault), template("* %shared_text"), payload) }
        }

        assertEquals(bookmarksOriginal + "* A good read\n", store.read("bookmarks.org"))
    }
}
