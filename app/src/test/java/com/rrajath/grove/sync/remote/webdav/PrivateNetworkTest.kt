package com.rrajath.grove.sync.remote.webdav

import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress

/** The first and last address of each range plain HTTP is allowed to, and their neighbours outside. */
class PrivateNetworkTest {
    private fun assertPrivate(expected: Boolean, vararg addresses: String) =
        addresses.forEach { assertEquals(it, expected, InetAddress.getByName(it).isPrivate()) }

    @Test
    fun `private ranges`() = assertPrivate(
        true,
        "10.0.0.0", "10.255.255.255",
        "172.16.0.0", "172.31.255.255",
        "192.168.0.0", "192.168.255.255",
        "169.254.0.0", "169.254.255.255",
        "127.0.0.0", "127.255.255.255",
        "100.64.0.0", "100.127.255.255",
        "fc00::", "fdff:ffff::1",
        "fe80::", "febf:ffff::1",
        "::1",
        "::ffff:192.168.1.20",
    )

    @Test
    fun `everything around them is public`() = assertPrivate(
        false,
        "9.255.255.255", "11.0.0.0",
        "172.15.255.255", "172.32.0.0",
        "192.167.255.255", "192.169.0.0",
        "169.253.255.255", "169.255.0.0",
        "126.255.255.255", "128.0.0.0",
        "100.63.255.255", "100.128.0.0",
        "fbff:ffff::1", "fe00::1",
        "fe7f:ffff::1", "fec0::1",
        "::2", "::ffff:8.8.8.8",
        "8.8.8.8", "93.184.216.34", "0.0.0.0", "2606:2800:220:1::1",
    )
}
