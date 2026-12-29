package com.rrajath.grove.sync.remote.webdav

import com.rrajath.grove.sync.remote.LocalFileException
import com.rrajath.grove.sync.remote.RemoteFileException
import com.rrajath.grove.sync.remote.UploadBody
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException
import kotlin.concurrent.thread

/** Who gets the password, where a request may go, and which answers count as a listing. */
class WebDavTransportTest {

    private val web = MockWebServer().apply { start() }

    /** A second server: another port is another machine as far as the rules go. */
    private val other = MockWebServer().apply { start() }

    @After
    fun stop() {
        web.close()
        other.close()
    }

    private val dns = FakeDns(listOf("127.0.0.1"))

    private fun backend(address: String = web.url("/notes/").toString(), client: OkHttpClient = OkHttpClient()) =
        WebDavBackend(account(address), client, dns)

    private fun named(name: String) = web.url("/notes/").newBuilder().host(name).build().toString()

    private inline fun <reified T : Throwable> assertFails(noinline request: suspend () -> Unit): T =
        assertThrows(T::class.java) { runBlocking { request() } }

    // Plain HTTP

    @Test
    fun `http to a name with any public address sends nothing`() {
        dns.addresses = listOf("127.0.0.1", "93.184.216.34")
        assertFails<PublicHttpException> { backend(named("notes.example.com")).listFolder("") }
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `http to a public address typed as a number is refused`() {
        assertFails<PublicHttpException> { backend("http://93.184.216.34/notes").listFolder("") }
        assertFails<PublicHttpException> { backend("http://[2606:2800:220:1::1]/notes").listFolder("") }
    }

    @Test
    fun `a name that turns public later gets no request and no password`() = runBlocking {
        val address = named("nas.example.com")
        web.enqueue(CHALLENGE)
        web.enqueue(listing("/notes/"))
        backend(address).listFolder("")
        val before = web.requestCount

        dns.addresses = listOf("93.184.216.34")
        assertFails<PublicHttpException> { backend(address).listFolder("") }

        assertEquals(before, web.requestCount)
    }

    // The password

    @Test
    fun `the first request of each pass carries no password, and it goes only to an answered challenge`() = runBlocking {
        val backend = backend()
        repeat(2) {
            web.enqueue(CHALLENGE)
            web.enqueue(listing("/notes/", "a.org"))
            web.enqueue(answer(200, "a"))

            backend.onPassStart()
            backend.listFolder("")
            backend.get("a.org") { it.readBytes() }

            assertNull(web.next()!!.headers["Authorization"])
            assertNotNull(web.next()!!.headers["Authorization"])
            assertNotNull(web.next()!!.headers["Authorization"]) // Same connection, already asked.
        }
    }

    @Test
    fun `a server that never asks never gets the password`() = runBlocking {
        web.enqueue(listing("/notes/"))
        backend().listFolder("")
        assertNull(web.next()!!.headers["Authorization"])
    }

    @Test
    fun `a new connection has to ask again`() = runBlocking {
        val backend = backend()
        web.enqueue(CHALLENGE)
        web.enqueue(listing("/notes/").newBuilder().addHeader("Connection", "close").build())
        web.enqueue(answer(200, "a"))

        backend.listFolder("")
        backend.get("a.org") { it.readBytes() }

        repeat(2) { web.next() }
        assertNull(web.next()!!.headers["Authorization"])
    }

    @Test
    fun `a wrong password is tried once and reported`() {
        web.enqueue(CHALLENGE)
        web.enqueue(CHALLENGE)
        assertFails<SignInRejectedException> { backend().listFolder("") }
        assertEquals(2, web.requestCount)
    }

    @Test
    fun `no failure names the server or the login`() {
        dns.addresses = emptyList()
        web.enqueue(CHALLENGE)
        web.enqueue(CHALLENGE)
        val failures = listOf(
            assertFails<IOException> { backend().listFolder("") },
            assertFails<IOException> { WebDavBackend(account("https://notes.invalid/x"), dns = okhttp3.Dns.SYSTEM).listFolder("") },
        )
        for (failure in failures) {
            for (secret in listOf("127.0.0.1", "notes.invalid", "alex", PASSWORD)) {
                assertFalse(failure.message!!, secret in failure.message!!)
            }
        }
        assertFalse("127.0.0.1" in account("http://127.0.0.1").toString())
    }

    // Redirects

    private fun redirect(to: String, code: Int = 302) = answer(code, "", "Location", to)

    @Test
    fun `a redirect on the same server is followed with the same method`() = runBlocking {
        web.enqueue(redirect("/dav/", 301))
        web.enqueue(listing("/dav/", "a.org"))

        assertEquals(listOf("a.org"), backend().listFolder("").map { it.path })

        web.next()
        assertEquals("PROPFIND", web.next()!!.method)
    }

    @Test
    fun `a redirect from a private to a public address is not followed`() {
        web.enqueue(redirect("http://notes.example.com/notes/"))
        assertFails<NotWebDavException> { backend().listFolder("") }
        assertEquals(1, web.requestCount)
    }

    @Test
    fun `a redirect to another server is not followed`() {
        web.enqueue(redirect(other.url("/notes/").toString()))
        other.enqueue(CHALLENGE)
        assertFails<NotWebDavException> { backend().listFolder("") }
        assertEquals(0, other.requestCount)
    }

    @Test
    fun `a redirect loop ends`() {
        repeat(20) { web.enqueue(redirect("/notes/")) }
        assertFails<NotWebDavException> { backend().listFolder("") }
        assertTrue(web.requestCount < 20)
    }

    // HTTPS

    private val authority = HeldCertificate.Builder().certificateAuthority(0).build()
    private val certificate = HeldCertificate.Builder().addSubjectAlternativeName(web.hostName).signedBy(authority).build()

    private fun useHttps() = web.useHttps(
        HandshakeCertificates.Builder().heldCertificate(certificate, authority.certificate).build().sslSocketFactory(),
    )

    private fun trusting(): OkHttpClient {
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(authority.certificate).build()
        return OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
    }

    @Test
    fun `backends sharing a connection each wait to be asked for the password`() = runBlocking {
        useHttps()
        val shared = trusting()
        web.enqueue(CHALLENGE)
        repeat(2) { web.enqueue(listing("/notes/")) }

        backend(client = shared).listFolder("")
        backend(client = shared).listFolder("")

        web.next()
        assertNotNull(web.next()!!.headers["Authorization"])
        val second = web.next()!!
        assertNull(second.headers["Authorization"])
        assertEquals("the connection is reused", 0, second.connectionIndex)
    }

    @Test
    fun `a redirect from https to http is not followed`() {
        useHttps()
        web.enqueue(redirect(other.url("/notes/").toString()))
        assertFails<NotWebDavException> { backend(client = trusting()).listFolder("") }
        assertEquals(1, web.requestCount)
        assertEquals(0, other.requestCount)
    }

    @Test
    fun `an untrusted certificate is refused before any request`() {
        useHttps()
        val failure = assertFails<ServerUnreachableException> { backend().listFolder("") }
        assertTrue(failure.cause.toString(), failure.cause is SSLException)
        assertEquals(0, web.requestCount)
    }

    // Answers

    private fun listingFails(answer: MockResponse) {
        web.enqueue(answer)
        assertFails<IOException> { backend().listFolder("") }
    }

    @Test
    fun `only one complete listing of the folder asked for is believed`() {
        val good = listing("/notes/", "a.org", "b.org").body!!.let { body ->
            okio.Buffer().also { body.writeTo(it) }.readUtf8()
        }
        listingFails(answer(200, "<!DOCTYPE html><html><body>Sign in to the Wi-Fi</body></html>"))
        listingFails(answer(207, "<!DOCTYPE html><html><body>Sign in to the Wi-Fi</body></html>"))
        listingFails(answer(207, "<html/>"))
        listingFails(answer(207, ""))
        listingFails(answer(207, good.dropLast(20)))
        listingFails(answer(207, good.replace("<href>/notes/b.org", "<href>/elsewhere/b.org")))
        listingFails(answer(207, good.replace("<href>/notes/</href>", "<href>/notes/c/</href>")))
        // One file the server couldn't read must not look deleted.
        listingFails(answer(207, good.replace("</multistatus>", "<response><href>/notes/c.org</href><status>HTTP/1.1 403 Forbidden</status></response></multistatus>")))
        listingFails(answer(207, good.replace("<getetag>\"e\"</getetag>", "")))
        // The same body, cut by the connection.
        listingFails(answer(207, good).newBuilder().onResponseBody(SocketEffect.ShutdownConnection).build())
        listingFails(answer(500))
    }

    @Test
    fun `a listing with a DOCTYPE is refused, so no entity is expanded`() {
        val good = okio.Buffer().also { listing("/notes/", "a.org").body!!.writeTo(it) }.readUtf8()
        listingFails(answer(207, good.replace("<multistatus", "<!DOCTYPE multistatus [<!ENTITY a \"aaaa\">]><multistatus")))
    }

    @Test
    fun `a missing vault folder is told apart from a missing subfolder`() {
        web.enqueue(answer(404))
        assertFails<ServerFolderMissingException> { backend().listFolder("") }
        web.enqueue(answer(404))
        assertFails<ServerStatusException> { backend().listFolder("projects") }
    }

    @Test
    fun `a server without etags gets revisions from time and size, never sent as If-Match`() = runBlocking {
        val props = "<getlastmodified>Wed, 23 Dec 2026 08:00:00 GMT</getlastmodified>"
        val body = okio.Buffer().also { listing("/notes/", "a.org").body!!.writeTo(it) }.readUtf8()
        web.enqueue(answer(207, body.replace("<getetag>\"e\"</getetag>", props)))
        web.enqueue(answer(204))
        val backend = backend()

        val revision = backend.listFolder("").single().revision
        assertEquals("Wed, 23 Dec 2026 08:00:00 GMT:1", revision)
        backend.delete("a.org", revision)

        web.next()
        assertNull(web.next()!!.headers["If-Match"])
    }

    @Test
    fun `one refused file doesn't end the pass, a full or throttling server does`() {
        for (code in listOf(400, 403, 413, 423, 500)) {
            web.enqueue(answer(code))
            assertFails<RemoteFileException> { backend().put("a.org", null, upload("x")) }
        }
        for (code in listOf(429, 503, 507)) {
            web.enqueue(answer(code))
            assertEquals(code, assertFails<ServerStatusException> { backend().put("a.org", null, upload("x")) }.status)
        }
    }

    /** Seafile's own nginx drops the port from the host name, so on another port it answers every move so. */
    @Test
    fun `a move answered with 502 is refused, unless the server really is down`() = runBlocking {
        val file = "<response><href>/notes/a.org</href><propstat><prop><resourcetype/><getetag>\"e\"</getetag>" +
            "<getcontentlength>1</getcontentlength></prop><status>HTTP/1.1 200 OK</status></propstat></response>"
        web.enqueue(answer(502))
        web.enqueue(answer(207, """<?xml version="1.0"?><multistatus xmlns="DAV:">$file</multistatus>"""))
        assertFalse(backend().move("a.org", "b.org", "\"e\""))

        repeat(2) { web.enqueue(answer(502)) }
        assertEquals(502, assertFails<ServerStatusException> { backend().move("a.org", "b.org", "\"e\"") }.status)
    }

    @Test
    fun `a download that is cut short fails`() {
        web.enqueue(answer(200, "x".repeat(200_000)).newBuilder().onResponseBody(SocketEffect.ShutdownConnection).build())
        assertFails<ServerUnreachableException> { backend().get("a.org") { it.readBytes() } }
    }

    @Test
    fun `an upload is resent from its start after a challenge`() = runBlocking {
        web.enqueue(CHALLENGE)
        web.enqueue(answer(201))
        val body = upload("* Note\n")

        backend().put("a.org", null, body)

        web.next()
        assertEquals("* Note\n", web.next()!!.body!!.utf8())
        assertNotNull(body.sentHash())
    }

    @Test
    fun `a large upload into a new folder arrives where the server refuses it without reading it`() = runBlocking {
        HangingUpServer().use { server ->
            backend("http://127.0.0.1:${server.port}/notes").put("data/3f/v.mp4", null, UploadBody(LARGE) { ByteArray(LARGE.toInt()).inputStream() })
            assertEquals(LARGE, server.files["/notes/data/3f/v.mp4"])
        }
    }

    @Test
    fun `an upload that breaks off in a folder that is there is not sent twice`() {
        HangingUpServer(folders = setOf("/notes/data"), hangsUpAlways = true).use { server ->
            assertFails<ServerUnreachableException> {
                backend("http://127.0.0.1:${server.port}/notes").put("data/v.mp4", null, UploadBody(LARGE) { ByteArray(LARGE.toInt()).inputStream() })
            }
            assertEquals(1, server.uploads.get())
        }
    }

    /** Like rclone: refuses an upload into a missing folder at once and hangs up, so the client only sees a broken connection. */
    private class HangingUpServer(folders: Set<String> = emptySet(), private val hangsUpAlways: Boolean = false) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val folders = (folders + "/notes").toMutableSet()
        val port = socket.localPort
        val files = ConcurrentHashMap<String, Long>()
        val uploads = AtomicInteger()

        init {
            thread(isDaemon = true) { runCatching { while (true) serve(socket.accept()) } }
        }

        /** One request per connection. */
        private fun serve(client: Socket) = client.use {
            val input = it.getInputStream().buffered()
            fun line() = buildString { while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) } }
            val (method, target) = line().split(' ')
            val path = target.trimEnd('/')
            var length = 0L
            while (true) {
                val header = line().ifEmpty { break }
                if (header.startsWith("Content-Length:", ignoreCase = true)) length = header.substringAfter(':').trim().toLong()
            }
            val hasParent = path.substringBeforeLast('/') in folders
            if (method == "PUT") {
                uploads.incrementAndGet()
                if (!hasParent || hangsUpAlways) {
                    it.setSoLinger(true, 0) // Closing now resets the connection.
                    return@use
                }
            }
            var read = 0L
            val buffer = ByteArray(65_536)
            while (read < length) read += input.read(buffer, 0, minOf(buffer.size.toLong(), length - read).toInt()).also { n -> check(n > 0) }
            var body = ""
            val status = when (method) {
                "PUT" -> 201.also { files[path] = read }
                "MKCOL" -> if (path in folders) 405 else if (!hasParent) 409 else 201.also { folders += path }
                "PROPFIND" -> if (path !in folders) 404 else 207.also { body = listing("$path/").body!!.let { b -> Buffer().also(b::writeTo).readUtf8() } }
                else -> 400
            }
            it.getOutputStream().write("HTTP/1.1 $status X\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray())
        }

        override fun close() = socket.close()
    }

    @Test
    fun `a file that shrinks while uploading is a problem with that file`() {
        web.enqueue(answer(201))
        assertFails<LocalFileException> {
            backend().put("a.org", null, UploadBody(1_000_000) { ByteArray(10).inputStream() })
        }
    }

    @Test
    fun `typed addresses`() {
        fun parsed(typed: String) = parseWebDavAddress(typed)?.toString()
        assertEquals("https://cloud.example.com/dav/my%20notes/", parsed(" cloud.example.com/dav/my notes "))
        assertEquals("http://192.168.1.20:8080/", parsed("http://192.168.1.20:8080"))
        assertEquals("https://a.example/x/", parsed("https://a.example/x/?y=1#z"))
        assertNull(parsed("https://alex:secret@a.example/x"))
        assertNull(parsed("ftp://a.example"))
        assertNull(parsed("https://"))
        assertNull(parsed(""))
    }

    private companion object {
        /** More than the socket buffers take, so the client is still sending when the server hangs up. */
        const val LARGE = 20_000_000L
    }
}
