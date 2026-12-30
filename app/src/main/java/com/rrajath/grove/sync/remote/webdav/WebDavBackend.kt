package com.rrajath.grove.sync.remote.webdav

import com.rrajath.grove.sync.remote.LocalFileException
import com.rrajath.grove.sync.remote.RemoteAccount
import com.rrajath.grove.sync.remote.RemoteBackend
import com.rrajath.grove.sync.remote.RemoteEntry
import com.rrajath.grove.sync.remote.RemoteFileException
import com.rrajath.grove.sync.remote.StaleRevisionException
import com.rrajath.grove.sync.remote.UploadBody
import com.rrajath.grove.sync.remote.isPlainName
import com.rrajath.grove.vault.vaultPath
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Connection
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.Proxy
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit

/**
 * What every [WebDavBackend] builds its client from, so they share one connection pool and its
 * threads. Which connections may carry the password stays with each backend.
 */
private val sharedClient by lazy { OkHttpClient() }

/**
 * A vault folder on a WebDAV server. Blocks the calling thread while a request runs, so call it on
 * an I/O dispatcher; cancelling the coroutine aborts the request.
 *
 * Transport rules (ADR 0014):
 * - `http://` works only while every address of the server's name is private.
 * - The password is sent only on a connection whose server has asked for it.
 * - A redirect is followed only to the same scheme, host and port. Anything else could hand notes
 *   or the password to another machine.
 */
class WebDavBackend(
    account: RemoteAccount,
    client: OkHttpClient = sharedClient,
    dns: Dns = Dns.SYSTEM,
) : RemoteBackend {
    private val base: HttpUrl = requireNotNull(parseWebDavAddress(account.address)) { "Not a WebDAV address" }
    private val login = Credentials.basic(account.username, account.password, Charsets.UTF_8)

    /**
     * Connections whose server asked for the password. Sending it along from then on saves every
     * upload from going out twice, and still gives it to no machine that didn't ask.
     */
    private val challenged: MutableSet<Connection> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val http: OkHttpClient = client.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .apply {
            if (base.isHttps) {
                dns(dns)
            } else {
                dns(PrivateOnlyDns(dns))
                // A proxy would do its own lookup, and could pass the request on to a public address.
                proxy(Proxy.NO_PROXY)
            }
        }
        .authenticator { _, response ->
            val refused = (response.networkResponse ?: response).request.header(AUTHORIZATION) != null
            val basic = response.challenges().any { it.scheme.equals("Basic", ignoreCase = true) }
            if (refused || !basic) null else response.request.newBuilder().header(AUTHORIZATION, login).build()
        }
        .addNetworkInterceptor { chain ->
            val connection = chain.connection()
            val request = chain.request()
            val asked = connection != null && connection in challenged
            val response = chain.proceed(
                if (asked && request.header(AUTHORIZATION) == null) {
                    request.newBuilder().header(AUTHORIZATION, login).build()
                } else {
                    request
                },
            )
            if (response.code == 401 && connection != null) challenged += connection
            response
        }
        .build()

    /** The first request of a pass never carries the password. */
    override fun onPassStart() = challenged.clear()

    override suspend fun listFolder(dir: String): List<RemoteEntry> {
        return propfind(url(dir, folder = true), depth = "1") { resources, at ->
            val folder = segments(at)
            val (self, children) = resources.map { segments(at, it) to it }.partition { it.first == folder }
            if (self.singleOrNull()?.second?.isCollection != true) throw NotWebDavException("not a folder listing")
            children.map { (segments, resource) ->
                if (segments.dropLast(1) != folder) throw NotWebDavException("a file from another folder")
                entry(vaultPath(dir, segments.last()), resource)
            }
        } ?: throw if (dir.isEmpty()) ServerFolderMissingException() else ServerStatusException(404)
    }

    override suspend fun stat(path: String): RemoteEntry? =
        propfind(url(path), depth = "0") { resources, at ->
            resources.singleOrNull()?.takeIf { segments(at, it) == segments(at) }
                ?: throw NotWebDavException("an answer about something else")
        }?.let { entry(path, it) }

    override suspend fun <T> get(path: String, read: (InputStream) -> T): T =
        // Asking for no compression keeps the size comparable with the listing's.
        send(Request.Builder().url(url(path)).header("Accept-Encoding", "identity").build()) { response ->
            if (response.code != 200) throw fileFailure(path, response)
            read(response.stream())
        }

    override suspend fun put(path: String, expected: String?, body: UploadBody): String? {
        val request = Request.Builder().url(url(path)).put(body.asRequestBody())
        if (expected == null) request.header("If-None-Match", "*") else request.ifMatch(expected)
        return sendIntoFolder(path, request.build()) { response ->
            when (response.code) {
                200, 201, 204 -> response.header("ETag")?.let(::normalizedEtag)
                412 -> throw StaleRevisionException(path)
                else -> throw fileFailure(path, response)
            }
        }
    }

    override suspend fun delete(path: String, expected: String) =
        send(Request.Builder().url(url(path)).delete().ifMatch(expected).build()) { response ->
            when (response.code) {
                200, 202, 204, 404 -> Unit
                412 -> throw StaleRevisionException(path)
                else -> throw fileFailure(path, response)
            }
        }

    override suspend fun move(from: String, to: String, expected: String): Boolean {
        val request = Request.Builder().url(url(from)).method("MOVE", null)
            .header("Destination", url(to).toString())
            .header("Overwrite", "F")
            .ifMatch(expected)
            .build()
        val moved = sendIntoFolder(to, request) { response ->
            // To a move, 502 means that the target counts as another server (RFC 4918, 9.9.4), as behind
            // a proxy that changes the host name. If the server is down, asking for the file shows it.
            if (response.code in SERVER_WIDE && response.code != 502) throw ServerStatusException(response.code)
            response.code == 201 || response.code == 204
        }
        // A refusal can mean that the source changed or is gone, not only that the target is taken.
        if (!moved && stat(from)?.revision != expected) throw StaleRevisionException(from)
        return moved
    }

    /** What [read] makes of the resources at [url], or null when there is nothing there. */
    private suspend fun <T : Any> propfind(
        url: HttpUrl,
        depth: String,
        read: (List<DavResource>, HttpUrl) -> T,
    ): T? = send(Request.Builder().url(url).method("PROPFIND", PROPFIND_BODY).header("Depth", depth).build()) {
        when (it.code) {
            207 -> read(parseMultistatus(it.stream()), it.request.url)
            404 -> null
            in 200..299, 405, 501 -> throw NotWebDavException("status ${it.code} to PROPFIND")
            else -> throw ServerStatusException(it.code)
        }
    }

    /**
     * [send] for a request that puts something at [path]. Tried once more after creating the parent
     * folders if the answer can mean that they are missing: Nextcloud says 404 and rclone 403 where
     * the standard says 409. A server can also give that answer and hang up while a large file is
     * still being sent (rclone), which looks like a broken connection from here: then the server is
     * asked for the folder.
     */
    private suspend fun <T : Any?> sendIntoFolder(path: String, request: Request, read: (Response) -> T): T {
        val parent = path.substringBeforeLast('/', "")
        var parentMissing = false
        val first = try {
            send(request) { response ->
                parentMissing = parent.isNotEmpty() && response.code in PARENT_MISSING
                if (parentMissing) null else read(response)
            }
        } catch (e: ServerUnreachableException) {
            parentMissing = parent.isNotEmpty() && propfind(url(parent, folder = true), "0") { _, _ -> true } == null
            if (!parentMissing) throw e
            null
        }
        if (!parentMissing) {
            @Suppress("UNCHECKED_CAST")
            return first as T
        }
        createFolder(parent)
        return send(request, read)
    }

    private suspend fun createFolder(dir: String) {
        suspend fun create(): Boolean =
            send(Request.Builder().url(url(dir, folder = true)).method("MKCOL", null).build()) { response ->
                when (response.code) {
                    200, 201, 405 -> true // 405: it exists.
                    in PARENT_MISSING -> false
                    else -> throw fileFailure(dir, response)
                }
            }
        if (create()) return
        val parent = dir.substringBeforeLast('/', "")
        if (parent.isNotEmpty()) {
            createFolder(parent)
            if (create()) return
        }
        throw RemoteFileException("The server refused to create the folder $dir")
    }

    /** Runs [request], following redirects this class allows, and hands the final answer to [read]. */
    private suspend fun <T> send(request: Request, read: (Response) -> T): T {
        var next = request
        repeat(MAX_REDIRECTS) {
            var redirect: HttpUrl? = null
            val result = exchange(next) { response ->
                if (response.code == 401) throw SignInRejectedException()
                redirect = redirectTarget(response)
                if (redirect == null) read(response) else null
            }
            val target = redirect
            if (target == null) {
                @Suppress("UNCHECKED_CAST")
                return result as T
            }
            next = next.newBuilder().url(target).build()
        }
        throw NotWebDavException("too many redirects")
    }

    private fun redirectTarget(response: Response): HttpUrl? {
        if (response.code !in 300..399) return null
        val target = response.header("Location")?.let { response.request.url.resolve(it) }
        val sameServer = target != null &&
            target.scheme == base.scheme && target.host == base.host && target.port == base.port
        if (response.code == 303 || !sameServer) throw NotWebDavException("redirected elsewhere")
        return target
    }

    private suspend fun <T> exchange(request: Request, read: (Response) -> T): T {
        if (!request.url.isHttps) requirePrivateIfLiteral(request.url)
        val call = http.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            continuation.resumeWith(
                runCatching {
                    val response = try {
                        call.execute()
                    } catch (e: IOException) {
                        throw connectionFailure(e)
                    }
                    response.use(read)
                },
            )
        }
    }

    private fun entry(path: String, resource: DavResource): RemoteEntry {
        if (resource.isCollection) return RemoteEntry(path, isDir = true, revision = "", size = 0)
        val size = resource.size ?: throw NotWebDavException("a file without a size")
        val revision = resource.etag?.let(::normalizedEtag)
            ?: resource.lastModified?.let { "$it:$size" }
            ?: throw NotWebDavException("a file without an ETag or a modification time")
        return RemoteEntry(path, isDir = false, revision, size, resource.lastModified)
    }

    private fun url(path: String, folder: Boolean = false): HttpUrl = base.newBuilder().apply {
        // base ends in "/": an empty last segment, which the first added segment replaces.
        for (name in path.split('/').filter { it.isNotEmpty() }) {
            require(isPlainName(name)) { "Not a vault path: $path" }
            addPathSegment(name)
        }
        if (folder && path.isNotEmpty()) addPathSegment("")
    }.build()

    private companion object {
        const val AUTHORIZATION = "Authorization"
        const val MAX_REDIRECTS = 5

        val PARENT_MISSING = setOf(403, 404, 409)

        /** Answers about the server as a whole: the next file would fare no better. */
        val SERVER_WIDE = setOf(408, 429, 502, 503, 504, 507)

        val PROPFIND_BODY = (
            """<?xml version="1.0" encoding="utf-8"?><propfind xmlns="DAV:"><prop>""" +
                "<resourcetype/><getetag/><getlastmodified/><getcontentlength/></prop></propfind>"
            ).toRequestBody("application/xml; charset=utf-8".toMediaType())

        fun fileFailure(path: String, response: Response): IOException =
            if (response.code in SERVER_WIDE) {
                ServerStatusException(response.code)
            } else {
                RemoteFileException("The server answered ${response.code}: $path")
            }

        /** The decoded path of [resource], which a server gives as a full address or only a path. */
        fun segments(at: HttpUrl, resource: DavResource): List<String> =
            segments(at.resolve(resource.href) ?: throw NotWebDavException("an unreadable address"))

        fun segments(url: HttpUrl): List<String> = url.pathSegments.dropLastWhile { it.isEmpty() }
    }
}

private val STRONG_ETAG = Regex("\"[\\x21\\x23-\\x7e]*\"")

/** SeafDAV leaves the quotes out in listings but not in its other answers. */
private fun normalizedEtag(raw: String): String = if (raw.endsWith('"')) raw else "\"$raw\""

/** Only a strong ETag can be compared by the server. For the rest, [RemoteBackend]'s caller checks. */
private fun Request.Builder.ifMatch(revision: String): Request.Builder =
    if (STRONG_ETAG.matches(revision)) header("If-Match", revision) else this

private fun UploadBody.asRequestBody() = object : RequestBody() {
    override fun contentType() = null
    override fun contentLength() = size
    override fun writeTo(sink: BufferedSink) {
        open().use { sink.writeAll(it.source()) }
    }
}

/** The answer's body. A connection that breaks while it is read counts as unreachable. */
private fun Response.stream(): InputStream = object : FilterInputStream(body.byteStream()) {
    override fun read(): Int = guard { super.read() }
    override fun read(b: ByteArray, off: Int, len: Int): Int = guard { super.read(b, off, len) }

    private inline fun guard(read: () -> Int): Int = try {
        read()
    } catch (e: IOException) {
        throw connectionFailure(e)
    }
}

/** What OkHttp threw, unless it only passed on an exception raised here or by the upload's source. */
private fun connectionFailure(e: IOException): IOException =
    if (e is PublicHttpException || e is LocalFileException) e else ServerUnreachableException(e)
