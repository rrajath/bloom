package com.rrajath.grove.sync.remote

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit.DAYS

/**
 * Nothing is decided by which side's time is later. The servers here have no ETags, so their
 * times are part of the revision, which is where a comparison could creep in.
 */
class ClockSkewTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val start = 1_800_000_000_000L
    private val skews = listOf(-DAYS.toMillis(400), -DAYS.toMillis(1), 0L, DAYS.toMillis(1), DAYS.toMillis(400))

    private inner class Sides(val skew: Long) {
        var serverTime = start + skew
        val server = FakeRemoteBackend(clock = { serverTime })
        val rig = ReconcilerRig(tmp.newFolder(), server)

        fun writeHere(path: String, text: String, at: Long) {
            rig.write(path, text)
            assertTrue(File(rig.tree, path).setLastModified(at))
        }

        suspend fun agreeOn(path: String) {
            writeHere(path, "old", start)
            rig.sync()
        }

        fun assertBothHold(path: String, text: String) {
            assertEquals("skew $skew", text, rig.text(path))
            assertEquals("skew $skew", text, server.text(path))
        }
    }

    @Test
    fun `an edit here uploads whatever the server's clock says`() = runTest {
        for (skew in skews) with(Sides(skew)) {
            agreeOn("inbox.org")
            writeHere("inbox.org", "edited", start + 60_000)
            assertEquals(emptySet<String>(), rig.sync().conflicts)
            assertBothHold("inbox.org", "edited")
        }
    }

    @Test
    fun `an edit here stamped earlier than the last sync still uploads`() = runTest {
        for (skew in skews) with(Sides(skew)) {
            agreeOn("inbox.org")
            writeHere("inbox.org", "edited", start - DAYS.toMillis(2))
            rig.sync()
            assertBothHold("inbox.org", "edited")
        }
    }

    @Test
    fun `a server edit downloads even when it is stamped earlier`() = runTest {
        for (skew in skews) for (step in listOf(60_000L, -DAYS.toMillis(2))) with(Sides(skew)) {
            agreeOn("inbox.org")
            serverTime += step
            server.put("inbox.org", "edited there")
            assertEquals(emptySet<String>(), rig.sync().conflicts)
            assertBothHold("inbox.org", "edited there")
        }
    }

    @Test
    fun `edits on both sides conflict, and the later one doesn't win`() = runTest {
        for (skew in skews) with(Sides(skew)) {
            agreeOn("inbox.org")
            writeHere("inbox.org", "edited here", start + 60_000)
            serverTime += 120_000
            server.put("inbox.org", "edited there")
            assertEquals("skew $skew", setOf("inbox.org"), rig.sync().conflicts)
            assertEquals("edited here", rig.text("inbox.org"))
            assertEquals("edited there", server.text("inbox.org"))
        }
    }

    @Test
    fun `a new time on unchanged text changes nothing`() = runTest {
        for (skew in skews) with(Sides(skew)) {
            agreeOn("inbox.org")
            server.writes.clear()
            writeHere("inbox.org", "old", start + DAYS.toMillis(3))
            serverTime += DAYS.toMillis(5)
            server.touch("inbox.org")
            val result = rig.sync()
            assertEquals(emptySet<String>(), result.changedHere + result.changedOnServer + result.conflicts)
            assertTrue(server.writes.isEmpty())
            assertBothHold("inbox.org", "old")
        }
    }
}
