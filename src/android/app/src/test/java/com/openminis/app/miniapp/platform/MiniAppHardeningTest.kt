package com.openminis.app.miniapp.platform

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-miniapp-hardening] Pure-logic guards added in Faz 0:
 *  - net: host block-list, private/reserved address rules, allow-list, redirect target
 *  - background: interval band
 *  - package: entry-name, extension and zip-bomb ratio guards
 *
 * These run without Robolectric (no Android context touched).
 */
class MiniAppHardeningTest {

    // ---- net ----

    @Test
    fun `loopback and mDNS host names are blocked`() {
        assertTrue(MiniAppNet.isBlockedHostName("localhost"))
        assertTrue(MiniAppNet.isBlockedHostName("LOCALHOST."))
        assertTrue(MiniAppNet.isBlockedHostName("app.localhost"))
        assertTrue(MiniAppNet.isBlockedHostName("printer.local"))
        assertTrue(MiniAppNet.isBlockedHostName(""))
        assertFalse(MiniAppNet.isBlockedHostName("example.com"))
    }

    @Test
    fun `private and reserved IPv4 ranges are blocked`() {
        for (ip in listOf(
            "0.0.0.0", "10.1.2.3", "127.0.0.1", "169.254.1.1", "172.16.0.1",
            "172.31.255.255", "192.168.1.1", "100.64.0.1", "198.18.0.1", "224.0.0.1",
        )) {
            assertTrue("$ip must be blocked", MiniAppNet.isPrivateAddress(InetAddress.getByName(ip)))
        }
        for (ip in listOf("8.8.8.8", "1.1.1.1", "172.32.0.1", "100.128.0.1", "93.184.216.34")) {
            assertFalse("$ip must be allowed", MiniAppNet.isPrivateAddress(InetAddress.getByName(ip)))
        }
    }

    @Test
    fun `ipv6 loopback unique-local and link-local are blocked`() {
        assertTrue(MiniAppNet.isPrivateAddress(InetAddress.getByName("::1")))
        assertTrue(MiniAppNet.isPrivateAddress(InetAddress.getByName("fc00::1")))
        assertTrue(MiniAppNet.isPrivateAddress(InetAddress.getByName("fd12:3456::1")))
        assertTrue(MiniAppNet.isPrivateAddress(InetAddress.getByName("fe80::1")))
        assertFalse(MiniAppNet.isPrivateAddress(InetAddress.getByName("2606:4700:4700::1111")))
    }

    @Test
    fun `empty allow list permits public hosts and a non-empty one narrows to it`() {
        assertTrue(MiniAppNet.hostAllowed("api.example.com", emptyList()))
        assertTrue(MiniAppNet.hostAllowed("api.example.com", listOf("example.com")))
        assertTrue(MiniAppNet.hostAllowed("example.com", listOf("example.com")))
        assertTrue(MiniAppNet.hostAllowed("api.example.com", listOf("*.example.com")))
        assertFalse(MiniAppNet.hostAllowed("evil-example.com", listOf("example.com")))
        assertFalse(MiniAppNet.hostAllowed("api.example.com", listOf("other.com")))
    }

    @Test
    fun `host extraction only accepts https`() {
        assertEquals("api.example.com", MiniAppNet.hostOfHttps("https://api.example.com/v1/x?y=1"))
        assertEquals("api.example.com", MiniAppNet.hostOfHttps("https://user:pass@api.example.com:8443/x"))
        assertNull(MiniAppNet.hostOfHttps("http://api.example.com/x"))
        assertNull(MiniAppNet.hostOfHttps("ftp://api.example.com/x"))
    }

    @Test
    fun `redirect targets are re-validated per hop`() {
        val ok = MiniAppNet.redirectTargetAllowed(
            "https://a.example.com/x", "https://b.example.com/y", listOf("example.com"),
        )
        assertEquals("https://b.example.com/y", ok)
        // relative location resolves against the current url
        assertEquals(
            "https://a.example.com/z",
            MiniAppNet.redirectTargetAllowed("https://a.example.com/x", "/z", emptyList()),
        )
        // downgrade to http refused
        assertNull(MiniAppNet.redirectTargetAllowed("https://a.example.com/x", "http://a.example.com/y", emptyList()))
        // host outside allow list refused
        assertNull(MiniAppNet.redirectTargetAllowed("https://a.example.com/x", "https://evil.com/y", listOf("example.com")))
        // loopback refused
        assertNull(MiniAppNet.redirectTargetAllowed("https://a.example.com/x", "https://localhost/y", emptyList()))
        // missing location refused
        assertNull(MiniAppNet.redirectTargetAllowed("https://a.example.com/x", null, emptyList()))
    }

    @Test
    fun `dns resolution to a private address is refused and failure fails closed`() {
        assertTrue(
            MiniAppNet.resolvesToPrivate("x.test") { arrayOf(InetAddress.getByName("10.0.0.5")) },
        )
        assertFalse(
            MiniAppNet.resolvesToPrivate("x.test") { arrayOf(InetAddress.getByName("93.184.216.34")) },
        )
        assertTrue(
            MiniAppNet.resolvesToPrivate("x.test") { throw java.net.UnknownHostException("nope") },
        )
    }

    // ---- background ----

    @Test
    fun `background interval is clamped to 15 to 1440 minutes`() {
        assertTrue(MiniAppBackgroundScheduler.isValidInterval(15))
        assertTrue(MiniAppBackgroundScheduler.isValidInterval(1440))
        assertFalse(MiniAppBackgroundScheduler.isValidInterval(14))
        assertFalse(MiniAppBackgroundScheduler.isValidInterval(0))
        assertFalse(MiniAppBackgroundScheduler.isValidInterval(-5))
        assertFalse(MiniAppBackgroundScheduler.isValidInterval(1441))
        assertEquals(15, MiniAppBackgroundScheduler.clampInterval(0))
        assertEquals(15, MiniAppBackgroundScheduler.clampInterval(-99))
        assertEquals(1440, MiniAppBackgroundScheduler.clampInterval(99999))
        assertEquals(60, MiniAppBackgroundScheduler.clampInterval(60))
    }

    // ---- package ----

    @Test
    fun `package entry names reject traversal absolute and backslash paths`() {
        assertTrue(MiniAppPackage.isSafeEntryName("manifest.json"))
        assertTrue(MiniAppPackage.isSafeEntryName("code/main.js"))
        assertFalse(MiniAppPackage.isSafeEntryName("../evil.js"))
        assertFalse(MiniAppPackage.isSafeEntryName("code/../../evil.js"))
        assertFalse(MiniAppPackage.isSafeEntryName("/etc/passwd"))
        assertFalse(MiniAppPackage.isSafeEntryName("code\\main.js"))
        assertFalse(MiniAppPackage.isSafeEntryName(""))
        assertFalse(MiniAppPackage.isSafeEntryName("./manifest.json"))
    }

    @Test
    fun `package extension allow-list admits app files and refuses binaries`() {
        assertTrue(MiniAppPackage.isAllowedExtension("manifest.json"))
        assertTrue(MiniAppPackage.isAllowedExtension("code/main.js"))
        assertTrue(MiniAppPackage.isAllowedExtension("assets/logo.PNG"))
        assertTrue(MiniAppPackage.isAllowedExtension("assets/font.woff2"))
        assertFalse(MiniAppPackage.isAllowedExtension("code/run.sh"))
        assertFalse(MiniAppPackage.isAllowedExtension("bin/lib.so"))
        assertFalse(MiniAppPackage.isAllowedExtension("code/noext"))
        assertFalse(MiniAppPackage.isAllowedExtension("x.apk"))
    }

    @Test
    fun `zip bomb ratio over 100x is flagged`() {
        assertTrue(MiniAppPackage.ratioOverLimit(50L * 1024 * 1024, 100 * 1024))
        assertFalse(MiniAppPackage.ratioOverLimit(1024L * 1024, 512 * 1024))
        assertFalse(MiniAppPackage.ratioOverLimit(500_000, 500_000))
        assertFalse(MiniAppPackage.ratioOverLimit(100, 0))
    }
}
