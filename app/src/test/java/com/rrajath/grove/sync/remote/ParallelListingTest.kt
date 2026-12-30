package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import kotlin.random.Random

/** A pass lists a few folders at once, and nothing but its speed may show that. */
@OptIn(ExperimentalCoroutinesApi::class)
class ParallelListingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `lists four folders at a time`() = runTest {
        val server = FakeRemoteBackend()
        repeat(20) { server.put("d$it/n.org", "note $it") }
        var running = 0
        var most = 0
        server.before = { _, _ ->
            most = maxOf(most, ++running)
            delay(1_000)
            running--
        }
        assertEquals(20, listServer(server).files.size)

        assertEquals(4, most)
        assertEquals("the root, then 20 folders, four in each second", 6_000, currentTime)
    }

    @Test
    fun `lists the same in the same order as one folder after the other`() = runTest {
        repeat(20) { seed ->
            val random = Random(seed)
            val server = FakeRemoteBackend()
            repeat(40) { n ->
                val depth = random.nextInt(4)
                val dirs = List(depth) { listOf("a", "b", "c", ".git").random(random) }
                server.put((dirs + "n$n.org").joinToString("/"), "note $n")
            }
            suspend fun list(atOnce: Int) = listServer(server, atOnce).let { it.files.toList() to it.folders.toList() }
            val oneByOne = list(1)
            server.before = { _, _ -> delay(random.nextLong(1, 5_000)) } // Answers arrive in any order.
            assertEquals("seed $seed", oneByOne, list(4))
        }
    }

    @Test
    fun `one folder that can't be listed ends the pass, stops the other requests and deletes nothing`() = runTest {
        val rig = ReconcilerRig(tmp.newFolder())
        repeat(6) { rig.write("d$it/n.org", "note $it") }
        rig.sync()
        rig.server.writes.clear()
        val before = rig.contents()
        val asked = mutableListOf<String>()
        var stopped = 0
        rig.server.before = { op, path ->
            if (op == Op.LIST && path.isNotEmpty()) {
                asked += path
                if (path == "d2") {
                    delay(1_000) // While the folders before it are still on their way.
                    throw IOException("connection lost")
                }
                try {
                    awaitCancellation()
                } catch (e: CancellationException) {
                    stopped++
                    throw e
                }
            }
        }
        val result = rig.newReconciler(io = StandardTestDispatcher(testScheduler)).reconcile()

        assertEquals("connection lost", result.error?.message)
        assertEquals(listOf("d0", "d1", "d2", "d3"), asked)
        assertEquals(3, stopped)
        assertEquals(before, rig.contents())
        assertTrue(rig.server.writes.isEmpty())
    }
}
