package com.rrajath.grove.sync.remote.webdav

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.UnknownHostException

/** Each way "Test connection" can fail gets its own name. */
class ConnectionTestTest {

    private val web = MockWebServer().apply { start() }

    @After
    fun stop() = web.close()

    private fun test(address: String = web.url("/notes/").toString()) = runBlocking { testConnection(account(address)) }

    private fun assertFails(expected: ConnectionFailure, vararg answers: MockResponse) {
        answers.forEach(web::enqueue)
        assertEquals(ConnectionResult.Failed(expected), test())
    }

    @Test
    fun `a listing works and counts files`() {
        web.enqueue(CHALLENGE)
        web.enqueue(listing("/notes/", "a.org", "b.org"))
        assertEquals(ConnectionResult.Works(2), test())
    }

    @Test
    fun `failures are told apart`() {
        assertFails(ConnectionFailure.SIGN_IN_REJECTED, CHALLENGE, CHALLENGE)
        assertFails(ConnectionFailure.NOT_WEBDAV, answer(200, "<html/>"))
        assertFails(ConnectionFailure.NOT_WEBDAV, answer(405))
        assertFails(ConnectionFailure.FOLDER_MISSING, answer(404))
        assertFails(ConnectionFailure.UNREACHABLE, answer(503))
    }

    @Test
    fun `no server, and public http`() {
        val address = web.url("/notes/").toString()
        web.close()
        assertEquals(ConnectionResult.Failed(ConnectionFailure.UNREACHABLE), test(address))
        assertEquals(ConnectionResult.Failed(ConnectionFailure.PUBLIC_HTTP), test("http://93.184.216.34/"))
    }

    /** "localhost" has two addresses here and only one answers, like a server without working IPv6. */
    @Test
    fun `an untrusted certificate`() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName(web.hostName).build()
        web.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory())
        assertFails(ConnectionFailure.CERTIFICATE_NOT_TRUSTED)
    }

    @Test
    fun `plain http is checked by looking the name up only`() {
        val url = "http://nas.example.com/".toHttpUrl()
        assertNull(plainHttpProblem(url, FakeDns(listOf("192.168.1.20"))))
        assertEquals(ConnectionFailure.PUBLIC_HTTP, plainHttpProblem(url, FakeDns(listOf("192.168.1.20", "8.8.8.8"))))
        assertEquals(ConnectionFailure.PUBLIC_HTTP, plainHttpProblem("http://8.8.8.8/".toHttpUrl(), FakeDns(emptyList())))
        assertEquals(ConnectionFailure.UNREACHABLE, plainHttpProblem(url) { throw UnknownHostException() })
        assertEquals(0, web.requestCount)
    }
}
