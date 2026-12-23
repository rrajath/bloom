package com.rrajath.grove.sync.remote.webdav

import com.rrajath.grove.sync.remote.RemoteAccount
import com.rrajath.grove.sync.remote.UploadBody
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Dns
import okhttp3.Headers
import java.net.InetAddress
import java.util.concurrent.TimeUnit

const val PASSWORD = "correct horse"

/** Answers a [Dns] question from [addresses], which a test can change between requests. */
class FakeDns(var addresses: List<String>) : Dns {
    override fun lookup(hostname: String): List<InetAddress> = addresses.map { InetAddress.getByName(it) }
}

fun account(address: String) = RemoteAccount(address, "alex", PASSWORD)

fun upload(text: String) = text.toByteArray().let { bytes -> UploadBody(bytes.size.toLong()) { bytes.inputStream() } }

/** The next request the server got, or null when there is none. */
fun MockWebServer.next(): RecordedRequest? = takeRequest(0, TimeUnit.SECONDS)

fun answer(code: Int, body: String = "", vararg headers: String) =
    MockResponse(code = code, headers = Headers.headersOf(*headers), body = body)

val CHALLENGE = answer(401, "", "WWW-Authenticate", "Basic realm=\"notes\"")

/** A listing of [folder] (a server path ending in `/`) holding [files], each with ETag `"e"`. */
fun listing(folder: String, vararg files: String): MockResponse {
    fun response(href: String, props: String) =
        "<response><href>$href</href><propstat><prop>$props</prop><status>HTTP/1.1 200 OK</status></propstat></response>"
    val all = response(folder, "<resourcetype><collection/></resourcetype>") + files.joinToString("") {
        response(folder + it, "<resourcetype/><getetag>\"e\"</getetag><getcontentlength>1</getcontentlength>")
    }
    return answer(207, """<?xml version="1.0"?><multistatus xmlns="DAV:">$all</multistatus>""")
}

/** What one real server answered, by step, as `scripts/record-webdav-fixtures.py` saved it. */
class Recording(name: String) {
    private val steps: Map<String, MockResponse> =
        checkNotNull(javaClass.getResource("/webdav/$name.txt")).readText()
            .split(Regex("(?m)^### ")).filter { it.isNotBlank() }
            .associate { block ->
                val (head, body) = block.split("\n\n", limit = 2)
                val lines = head.lines()
                val headers = lines.drop(2).flatMap { it.split(": ", limit = 2) }
                lines[0] to answer(lines[1].toInt(), body.trimEnd('\n'), *headers.toTypedArray())
            }

    operator fun get(step: String): MockResponse = steps.getValue(step)
}
