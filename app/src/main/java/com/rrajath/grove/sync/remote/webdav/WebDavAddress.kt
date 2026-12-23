package com.rrajath.grove.sync.remote.webdav

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The address of a vault folder as the user typed it, or null when it can't be one. `https://` is
 * assumed when no scheme is given. The result always ends in `/` and carries no login or query.
 */
internal fun parseWebDavAddress(typed: String): HttpUrl? {
    val text = typed.trim()
    val url = (if ("://" in text) text else "https://$text").toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    return url.newBuilder().query(null).fragment(null).apply {
        if (url.pathSegments.last().isNotEmpty()) addPathSegment("")
    }.build()
}
