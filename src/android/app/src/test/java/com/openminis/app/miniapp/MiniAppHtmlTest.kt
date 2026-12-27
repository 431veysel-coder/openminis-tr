package com.openminis.app.miniapp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [T-miniapp-webview-hardening] Tur 2 P0 diliminin birim testleri:
 *  - WebView yalnızca asset kökenine (ve about:) gezinir
 *  - dosya çözümü filesDir dışına taşamaz (path traversal / mutlak yol reddi)
 */
class MiniAppHtmlTest {

    @Test
    fun `allows asset origin and about pages only`() {
        assertTrue(MiniAppHtml.isAllowedNavigationUrl("https://appassets.androidplatform.net/index.html"))
        assertTrue(MiniAppHtml.isAllowedNavigationUrl("HTTPS://APPASSETS.ANDROIDPLATFORM.NET/assets/app.js?v=1"))
        assertTrue(MiniAppHtml.isAllowedNavigationUrl("about:blank"))

        assertFalse(MiniAppHtml.isAllowedNavigationUrl(null))
        assertFalse(MiniAppHtml.isAllowedNavigationUrl(""))
        assertFalse(MiniAppHtml.isAllowedNavigationUrl("file:///data/data/com.minispro.app/files/secret.txt"))
        assertFalse(MiniAppHtml.isAllowedNavigationUrl("https://evil.example/index.html"))
        assertFalse(MiniAppHtml.isAllowedNavigationUrl("http://appassets.androidplatform.net/index.html"))
        assertFalse(MiniAppHtml.isAllowedNavigationUrl("javascript:alert(1)"))
        assertFalse(MiniAppHtml.isAllowedNavigationUrl("https://appassets.androidplatform.net.evil.example/x"))
        assertFalse(MiniAppHtml.isAllowedNavigationUrl("//appassets.androidplatform.net/index.html"))
        assertFalse(MiniAppHtml.isAllowedNavigationUrl("data:text/html,<h1>x</h1>"))
    }

    @Test
    fun `asset host spoofing via userinfo or port is rejected`() {
        assertFalse(MiniAppHtml.isAllowedNavigationUrl("https://appassets.androidplatform.net@evil.example/"))
        // port present but host is still the asset host → allowed (same origin host check)
        assertTrue(MiniAppHtml.isAllowedNavigationUrl("https://appassets.androidplatform.net:443/index.html"))
    }

    @Test
    fun `files outside the files root are rejected`() {
        val tmp = File(System.getProperty("java.io.tmpdir") ?: "/tmp")
        val root = File(tmp, "miniapp-html-root-test").apply { mkdirs() }
        val inside = File(root, "web/app1/index.html").apply { parentFile?.mkdirs(); writeText("<h1>x</h1>") }
        val sibling = File(tmp, "miniapp-html-root-test2/index.html").apply { parentFile?.mkdirs(); writeText("x") }
        val traversal = File(root, "web/../../../etc/hosts")

        assertTrue(MiniAppHtml.isWithinRoot(root, inside))
        assertTrue(MiniAppHtml.isWithinRoot(root, root))
        assertFalse(MiniAppHtml.isWithinRoot(root, sibling))
        assertFalse(MiniAppHtml.isWithinRoot(root, traversal))
    }
}
