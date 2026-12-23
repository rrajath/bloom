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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import javax.net.ssl.SSLException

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
}
