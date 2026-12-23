package com.rrajath.grove.sync.remote.webdav

import com.rrajath.grove.sync.remote.StaleRevisionException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * [WebDavBackend] against what real servers answered. rclone ignores `If-Match` and
 * `If-None-Match`; SeafDAV leaves the quotes off ETags in listings; the three disagree on the
 * status for a missing parent folder.
 */
@RunWith(Parameterized::class)
class WebDavRecordedTest(private val server: Server) {

    enum class Server(val folder: String, val checksRevisions: Boolean = true) {
        nextcloud("/remote.php/dav/files/alex/bloom-recording/"),
        seafdav("/seafdav/notes/bloom-recording/"),
        rclone("/notes/bloom-recording/", checksRevisions = false),
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun servers() = Server.entries
    }

    private val web = MockWebServer().apply { start() }

    @After
    fun stop() = web.close()

    private val recorded by lazy { Recording(server.name) }
    private val backend by lazy { WebDavBackend(account(web.url(server.folder).toString())) }

    private fun replay(vararg steps: String) = steps.forEach { web.enqueue(recorded[it]) }

    private fun assertStale(request: suspend () -> Unit) {
        assertThrows(StaleRevisionException::class.java) { runBlocking { request() } }
    }

    @Test
    fun `signs in when asked and lists files and folders under their exact names`() = runTest {
        replay("no-password", "list")

        val entries = backend.listFolder("").associateBy { it.path }

        assertEquals(setOf("inbox.org", "50% of #1 café.org", "projects", ".git"), entries.keys)
        assertEquals(setOf("projects", ".git"), entries.values.filter { it.isDir }.map { it.path }.toSet())
        assertEquals("* Inbox\n".length.toLong(), entries.getValue("inbox.org").size)
        assertNull(web.next()!!.headers["Authorization"])
        assertNotNull(web.next()!!.headers["Authorization"])
    }

    @Test
    fun `stat gives the listing's revision, and nothing for a missing file`() = runTest {
        replay("list", "stat", "stat-missing")

        val listed = backend.listFolder("").single { it.path == "inbox.org" }
        assertEquals(listed, backend.stat("inbox.org"))
        assertNull(backend.stat("gone.org"))
    }

    @Test
    fun `the listed revision goes back as If-Match`() = runTest {
        replay("stat", "delete")

        val revision = backend.stat("inbox.org")!!.revision
        backend.delete("inbox.org", revision)

        web.next()
        assertEquals(revision, web.next()!!.headers["If-Match"])
        assertTrue(revision, revision.matches(Regex("\"[^\"]+\"")))
    }

    @Test
    fun `reads a file`() = runTest {
        replay("get")
        assertEquals("* Inbox", backend.get("inbox.org") { it.readBytes().decodeToString() })
    }

    @Test
    fun `an upload reports the new revision`() = runTest {
        replay("put-new")

        assertNotNull(backend.put("new.org", expected = null, upload("* New\n")))

        val sent = web.next()!!
        assertEquals("*", sent.headers["If-None-Match"])
        assertEquals("* New\n", sent.body!!.utf8())
    }

    @Test
    fun `a stale write is refused by servers that check`() = runTest {
        if (!server.checksRevisions) return@runTest // RemoteWriter's own checks cover these.
        replay("put-stale", "put-taken", "delete-stale", "move-stale", "stat-missing")

        assertStale { backend.put("inbox.org", "\"stale\"", upload("x")) }
        assertStale { backend.put("new.org", null, upload("x")) }
        assertStale { backend.delete("moved.org", "\"stale\"") }
        assertStale { backend.move("new.org", "moved.org", "\"stale\"") }
    }

    @Test
    fun `missing parent folders are created for an upload`() = runTest {
        replay("put-no-parent", "mkcol-no-parent", "mkcol", "mkcol", "put-new")

        backend.put("a/b/deep.org", expected = null, upload("* Deep\n"))

        val requests = List(5) { web.next()!! }.map { it.method + " " + it.url.encodedPath.removePrefix(server.folder) }
        assertEquals(listOf("PUT a/b/deep.org", "MKCOL a/b/", "MKCOL a/", "MKCOL a/b/", "PUT a/b/deep.org"), requests)
    }

    @Test
    fun `missing parent folders are created for a move`() = runTest {
        replay("move-no-parent", "mkcol", "move")
        assertTrue(backend.move("new.org", "no/new.org", "\"r\""))
    }

    @Test
    fun `a folder that exists is not an error`() = runTest {
        replay("put-no-parent", "mkcol-exists", "put-new")
        assertNotNull(backend.put("a/deep.org", expected = null, upload("x")))
    }

    @Test
    fun `a move onto a taken name is refused, not a changed source`() = runTest {
        replay("stat", "move-taken", "stat")

        val revision = backend.stat("inbox.org")!!.revision
        assertFalse(backend.move("inbox.org", "taken.org", revision))

        web.next()
        val sent = web.next()!!
        assertEquals("F", sent.headers["Overwrite"])
        assertEquals(web.url(server.folder + "taken.org").toString(), sent.headers["Destination"])
    }

    @Test
    fun `deleting what is gone is fine`() = runTest {
        replay("delete-missing")
        backend.delete("moved.org", "\"r\"")
    }
}
