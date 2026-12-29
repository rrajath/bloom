package com.rrajath.grove.sync.remote

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** macOS `._*` files stay where they are: never downloaded, uploaded, deleted or pending. */
class AppleDoubleSyncTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val rig by lazy { ReconcilerRig(tmp.root) }

    @Test
    fun `AppleDouble files are left alone on both sides while dot-files sync`() = runTest {
        rig.server.put("inbox.org", "* A\n")
        rig.server.put("._inbox.org", "junk")
        rig.server.put("sub/._a.org", "junk")
        rig.server.put(".orgzlyignore", "drafts\n")
        rig.write("._local.org", "junk")
        rig.write("sub/._local.org", "junk")

        rig.sync()

        assertEquals(
            mapOf(
                "inbox.org" to "* A\n", ".orgzlyignore" to "drafts\n",
                "._local.org" to "junk", "sub/._local.org" to "junk",
            ),
            rig.contents(),
        )
        assertEquals(emptyList<Any>(), rig.server.writes)
        assertEquals(listOf(".orgzlyignore", "inbox.org"), rig.server.gets.sorted())
        assertEquals(emptyMap<String, PendingChange>(), rig.reconciler.pendingChanges())
    }

    /** What an earlier build left: the file on both sides, with a baseline. */
    private fun alreadySynced(path: String) {
        rig.server.put(path, "junk")
        rig.write(path, "junk")
        BaselineStore(rig.stateDir).apply {
            set(path, Baseline("old-hash", "old-revision", path))
            save()
        }
        rig.restart()
    }

    @Test
    fun `a downloaded AppleDouble file is not pending, and deleting it here spares the server's`() = runTest {
        alreadySynced("._inbox.org")
        assertEquals(emptyMap<String, PendingChange>(), rig.reconciler.pendingChanges())

        rig.delete("._inbox.org")
        assertEquals(emptyMap<String, PendingChange>(), rig.reconciler.pendingChanges())
        rig.sync()

        assertEquals("junk", rig.server.text("._inbox.org"))
        assertEquals(emptyList<Any>(), rig.server.writes)
    }

    @Test
    fun `a downloaded AppleDouble file that the server drops stays here, unsynced`() = runTest {
        alreadySynced("sub/._inbox.org")
        rig.server.remove("sub/._inbox.org")

        rig.sync()

        assertEquals("junk", File(rig.tree, "sub/._inbox.org").readText())
        assertEquals(emptyList<Any>(), rig.server.writes)
        assertEquals(emptyMap<String, PendingChange>(), rig.reconciler.pendingChanges())
    }
}
