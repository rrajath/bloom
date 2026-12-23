package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.remote.FakeRemoteBackend.Op
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** "A delete never removes an edit", whichever side deletes and whenever the edit arrives. */
class DeleteVersusEditTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun eachServer(block: suspend (ReconcilerRig) -> Unit) {
        for (honors in listOf(true, false)) {
            val rig = ReconcilerRig(tmp.newFolder(), FakeRemoteBackend(honorsExpected = honors))
            rig.agreeOn("other.org", "x") // An emptied server is an error, not a delete.
            rig.agreeOn("plans.org", "old")
            block(rig)
        }
    }

    private fun assertBothHold(rig: ReconcilerRig, text: String) {
        assertEquals(mapOf("other.org" to "x", "plans.org" to text), rig.contents())
        assertEquals(mapOf("other.org" to "x", "plans.org" to text), rig.server.contents())
    }

    @Test
    fun `deleted on the server, edited here`() = runTest {
        eachServer { rig ->
            rig.write("plans.org", "edited here")
            rig.server.remove("plans.org")
            rig.sync()
            assertBothHold(rig, "edited here")
        }
    }

    @Test
    fun `deleted here, edited on the server`() = runTest {
        eachServer { rig ->
            rig.delete("plans.org")
            rig.server.put("plans.org", "edited there")
            rig.sync()
            assertBothHold(rig, "edited there")
        }
    }

    @Test
    fun `edited on the server after the listing, before our delete`() = runTest {
        eachServer { rig ->
            rig.delete("plans.org")
            var edited = false
            rig.server.after = { op, _ ->
                if (op == Op.LIST && !edited) {
                    edited = true
                    rig.server.put("plans.org", "edited there")
                }
            }
            rig.sync()
            assertBothHold(rig, "edited there")
        }
    }

    @Test
    fun `deleted on the server after the listing, before our upload`() = runTest {
        eachServer { rig ->
            rig.write("plans.org", "edited here")
            rig.server.after = { op, _ -> if (op == Op.LIST) rig.server.remove("plans.org") }
            rig.sync()
            assertBothHold(rig, "edited here")
        }
    }

    @Test
    fun `edited here after the listing showed the server's delete`() = runTest {
        eachServer { rig ->
            rig.server.remove("plans.org")
            rig.write("aaa.org", "runs first")
            // aaa.org uploads before plans.org is deleted here, after the pass was planned.
            rig.server.after = { op, _ -> if (op == Op.PUT) rig.write("plans.org", "edited here") }
            rig.sync()
            assertEquals("edited here", rig.text("plans.org"))

            rig.server.after = { _, _ -> }
            rig.sync()
            assertEquals("edited here", rig.text("plans.org"))
            assertEquals("edited here", rig.server.text("plans.org"))
        }
    }

    @Test
    fun `created again on the server right after our delete`() = runTest {
        eachServer { rig ->
            rig.delete("plans.org")
            rig.server.after = { op, _ -> if (op == Op.DELETE) rig.server.put("plans.org", "new there") }
            assertEquals(setOf("plans.org"), rig.sync().changedDuringWrite)

            rig.server.after = { _, _ -> }
            rig.sync()
            assertBothHold(rig, "new there")
        }
    }
}
