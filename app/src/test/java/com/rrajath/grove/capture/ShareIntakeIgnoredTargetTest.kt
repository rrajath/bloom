package com.rrajath.grove.capture

import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.Vault
import java.io.File
import java.time.LocalDateTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Shares saved into a file the ignore rules hide (share-intake spec): the file gains the
 * entry, and the confirmation says it won't show in the app. Real store with real rules;
 * assertions on stored bytes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class ShareIntakeIgnoredTargetTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<TestGroveApplication>()
    private val app get() = context.getString(R.string.app_name)
    private val messages = mutableListOf<String>()
    private val payload = SharedPayload(text = "A good read", url = "https://example.com/a", subject = "A good read")

    private fun deps(rules: String) = ShareIntake.Deps(
        settings = FakeSettingsRepository(
            GroveSettings(
                vaults = localVaults("content://vault/tree"),
                shareTargetFile = "inbox",
                fetchSharedLinkTitles = false,
                addCreatedToNewNotes = false,
            ),
        ),
        vault = MutableStateFlow(Vault(JvmFileStore(tmp.root, IgnorePatterns(rules)))),
        sync = FakeSyncTrigger(),
        context = context,
        newOrgId = { "new-id" },
        fetchTitle = { null },
        notify = { messages += it },
        now = { LocalDateTime.of(2026, 12, 19, 9, 30) },
        cpu = UnconfinedTestDispatcher(),
    )

    private val bookmarks = CaptureTemplate(
        id = "bookmark",
        name = "Bookmark",
        targetFile = "bookmarks.org",
        location = TargetLocation.BottomOfFile,
        template = "* [[%shared_url][%shared_text]]",
    )

    @Test
    fun `default destination ignored - written, and the message says it won't show`() = runTest {
        File(tmp.root, "inbox.org").writeText("* Older\n")

        ShareIntake.consumeShare(deps("inbox.org"), payload)

        assertTrue(File(tmp.root, "inbox.org").readText().contains("[[https://example.com/a][A good read]]"))
        assertFalse("no duplicate file", File(tmp.root, "inbox (1).org").exists())
        assertEquals(listOf("Saved to inbox. It's in your ignore list, so it won't show in $app."), messages)
    }

    @Test
    fun `default destination listed - the message is unchanged`() = runTest {
        File(tmp.root, "inbox.org").writeText("* Older\n")

        ShareIntake.consumeShare(deps("archive/"), payload)

        assertEquals(listOf("Saved to inbox"), messages)
    }

    @Test
    fun `one-tap template into an ignored file - the file gains the entry and the save is marked ignored`() = runTest {
        File(tmp.root, "bookmarks.org").writeText("* Older link\n")

        val saved = ShareIntake.saveToTemplate(deps("bookmarks.org"), bookmarks, payload)

        assertEquals("* Older link\n* [[https://example.com/a][A good read]]\n", File(tmp.root, "bookmarks.org").readText())
        assertTrue(saved!!.ignored)
    }

    @Test
    fun `one-tap template into a listed file is not marked ignored`() = runTest {
        File(tmp.root, "bookmarks.org").writeText("* Older link\n")

        val saved = ShareIntake.saveToTemplate(deps("inbox.org"), bookmarks, payload)

        assertFalse(saved!!.ignored)
    }
}
