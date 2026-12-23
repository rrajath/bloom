package com.rrajath.grove.sync.remote.webdav

import okhttp3.Dns
import okhttp3.HttpUrl
import java.net.Inet4Address
import java.net.InetAddress

/**
 * Whether this address can only be reached from the device's own network: home and office ranges,
 * link-local, loopback, and Tailscale's 100.64.0.0/10. Plain HTTP is allowed to nothing else.
 */
internal fun InetAddress.isPrivate(): Boolean {
    val b = address.map { it.toInt() and 0xff }
    return if (this is Inet4Address) {
        when (b[0]) {
            10, 127 -> true
            172 -> b[1] in 16..31
            192 -> b[1] == 168
            169 -> b[1] == 254
            100 -> b[1] in 64..127
            else -> false
        }
    } else {
        b[0] and 0xfe == 0xfc || // fc00::/7
            (b[0] == 0xfe && b[1] and 0xc0 == 0x80) || // fe80::/10
            isLoopbackAddress
    }
}

/**
 * Refuses to resolve a name unless every address it has is private. OkHttp asks before each new
 * connection, so a name that starts pointing at a public address is refused before anything is sent.
 */
internal class PrivateOnlyDns(private val dns: Dns) : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        dns.lookup(hostname).onEach { if (!it.isPrivate()) throw PublicHttpException() }
}

/** OkHttp connects to a literal IP address without asking its [Dns], so those are checked here. */
internal fun requirePrivateIfLiteral(url: HttpUrl) {
    if (LITERAL_IP.matches(url.host) && !InetAddress.getByName(url.host).isPrivate()) throw PublicHttpException()
}

private val LITERAL_IP = Regex("[0-9a-fA-F]*:[0-9a-fA-F:.]*|[0-9.]+")
