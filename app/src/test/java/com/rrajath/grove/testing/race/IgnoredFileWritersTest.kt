package com.rrajath.grove.testing.race

import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.CaptureWriter
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.testing.support.GatedFileStore
import com.rrajath.grove.testing.support.raceWrites
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.LineEndingFileStore
import com.rrajath.grove.vault.Vault
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A capture into an ignored file races another writer of the same file that edits it
 * under [Vault.withWriteLock]. Ignored files are reached by path, not through the
 * listing, so the capture must still take the lock and re-read under it: both
 * changes must be in the stored bytes, whichever writer goes first.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IgnoredFileWritersTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val template = CaptureTemplate(
        id = "inbox", name = "Inbox", targetFile = "inbox.org",
        location = TargetLocation.BottomOfFile, template = "* %?",
    )

    private fun setUp(scope: TestScope): Pair<GatedFileStore, Vault> {
        File(tmp.root, "inbox.org").writeText("* Existing\n")
        val store = GatedFileStore(LineEndingFileStore(JvmFileStore(tmp.root, IgnorePatterns("inbox.org"))))
        val dispatcher = StandardTestDispatcher(scope.testScheduler)
        return store to Vault(store, parseDispatcher = dispatcher)
    }

    private suspend fun capture(vault: Vault, scope: TestScope) {
        CaptureWriter.upsert(
            vault, template, "* Captured", LocalDate.of(2026, 12, 19),
            bodyOnly = false, previous = null, cpu = StandardTestDispatcher(scope.testScheduler),
        )
    }

    /** Another writer of the same file (a refile, an undo, a widget action), under the lock. */
    private suspend fun edit(vault: Vault) = vault.withWriteLock {
        val text = vault.open("inbox.org")!!.text
        vault.save("inbox.org", text.replace("* Existing", "* Existing, edited"))
    }

    @Test
    fun `capture first, then a locked edit of the same ignored file`() = runTest {
        val (store, vault) = setUp(this)
        raceWrites(store, "inbox.org", first = { capture(vault, this) }, second = { edit(vault) })

        assertEquals("* Existing, edited\n* Captured\n", File(tmp.root, "inbox.org").readText())
    }

    @Test
    fun `a locked edit first, then a capture into the same ignored file`() = runTest {
        val (store, vault) = setUp(this)
        raceWrites(store, "inbox.org", first = { edit(vault) }, second = { capture(vault, this) })

        assertEquals("* Existing, edited\n* Captured\n", File(tmp.root, "inbox.org").readText())
    }
}
