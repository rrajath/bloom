package com.rrajath.grove.sync.remote.webdav

import com.rrajath.grove.sync.remote.RemoteAccount
import com.rrajath.grove.sync.remote.RemoteBackend
import okhttp3.Dns
import okhttp3.HttpUrl
import java.io.IOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class ConnectionFailure {
    SIGN_IN_REJECTED, NOT_WEBDAV, FOLDER_MISSING, UNREACHABLE, CERTIFICATE_NOT_TRUSTED, PUBLIC_HTTP
}

sealed interface ConnectionResult {
    /** [files] lie directly in the folder; subfolders aren't counted. */
    data class Works(val files: Int) : ConnectionResult
    data class Failed(val failure: ConnectionFailure) : ConnectionResult
}

/** Lists the folder of [account] once, with the client sync uses. */
suspend fun testConnection(
    account: RemoteAccount,
    backend: (RemoteAccount) -> RemoteBackend = { WebDavBackend(it) },
): ConnectionResult = try {
    ConnectionResult.Works(backend(account).listFolder("").count { !it.isDir })
} catch (e: IOException) {
    ConnectionResult.Failed(failureOf(e))
}

/**
 * Why Bloom may not or can't use plain HTTP to [url], or null when it may. Only looks the name up,
 * so the user can be asked about the unencrypted connection before anything is sent over it.
 */
internal fun plainHttpProblem(url: HttpUrl, dns: Dns = Dns.SYSTEM): ConnectionFailure? = try {
    requirePrivateIfLiteral(url)
    PrivateOnlyDns(dns).lookup(url.host)
    null
} catch (_: PublicHttpException) {
    ConnectionFailure.PUBLIC_HTTP
} catch (_: UnknownHostException) {
    ConnectionFailure.UNREACHABLE
}

private fun failureOf(e: IOException): ConnectionFailure = when (e) {
    is SignInRejectedException -> ConnectionFailure.SIGN_IN_REJECTED
    is ServerFolderMissingException -> ConnectionFailure.FOLDER_MISSING
    is PublicHttpException -> ConnectionFailure.PUBLIC_HTTP
    is ServerUnreachableException ->
        if (e.hasSslFailure()) ConnectionFailure.CERTIFICATE_NOT_TRUSTED else ConnectionFailure.UNREACHABLE
    is ServerStatusException ->
        if (e.status >= 500 || e.status == 429) ConnectionFailure.UNREACHABLE else ConnectionFailure.NOT_WEBDAV
    else -> ConnectionFailure.NOT_WEBDAV
}

/**
 * OkHttp reports a certificate no trusted authority vouches for, or one for another name, as an
 * SSLException. For a name with several addresses it throws one address's failure and attaches the
 * others' as suppressed, so the certificate's may be either.
 */
private fun ServerUnreachableException.hasSslFailure(): Boolean =
    cause.let { it is SSLException || it?.suppressed.orEmpty().any { other -> other is SSLException } }
