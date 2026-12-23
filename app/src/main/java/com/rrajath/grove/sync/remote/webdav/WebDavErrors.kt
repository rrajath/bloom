package com.rrajath.grove.sync.remote.webdav

import java.io.IOException

// None of these messages may name the server, the account or the password: they can reach the sync log.

/** The server answered 401 to the username and password, or offers no sign-in Bloom supports. */
class SignInRejectedException : IOException("The server rejected the sign-in")

/** Something answered, but not the way a WebDAV server does: a web page, a sign-in portal, broken XML. */
class NotWebDavException(reason: String) : IOException("Not a WebDAV answer: $reason")

/** The vault's folder isn't on the server. */
class ServerFolderMissingException : IOException("The server has no folder at this address")

/** Plain HTTP to an address outside the private network. Nothing was sent. */
class PublicHttpException : IOException("Plain HTTP is only allowed on a private network")

/** The server couldn't be reached, or the connection broke. [cause] can name the server; don't log it. */
class ServerUnreachableException(cause: IOException) :
    IOException("The server can't be reached (${cause.javaClass.simpleName})", cause)

/** The server refused or failed a request in a way that isn't about one file. */
class ServerStatusException(val status: Int) : IOException("The server answered $status")
