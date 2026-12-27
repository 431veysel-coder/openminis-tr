package com.openminis.app.miniapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tur 4: model yanıtından HTML çıkarma kuralları (saf fonksiyon, Android yok).
 * Model bazen kod bloğu içinde, bazen öncesinde açıklama metniyle HTML döner;
 * bu ayrıştırma yanlış keserse mini uygulama boş/bozuk kaydedilir.
 */
class MiniAppBuilderTest {

    @Test
    fun `plain html document is extracted unchanged`() {
        val html = "<!doctype html><html><body><h1>Selam</h1></body></html>"
        assertEquals(html, MiniAppBuilder.extractHtml(html))
    }

    @Test
    fun `markdown code fence wrapper is stripped`() {
        val raw = "İşte uygulaman:\n```html\n<!doctype html><html><body>x</body></html>\n```\nUmarım beğenirsin."
        val out = MiniAppBuilder.extractHtml(raw)
        assertEquals("<!doctype html><html><body>x</body></html>", out)
    }

    @Test
    fun `leading prose before doctype is dropped`() {
        val raw = "Tabii! İşte kod:\n<!DOCTYPE html>\n<html><body>ok</body></html>\n"
        assertEquals("<!DOCTYPE html>\n<html><body>ok</body></html>", MiniAppBuilder.extractHtml(raw))
    }

    @Test
    fun `html tag start without doctype is accepted case-insensitively`() {
        val raw = "bla <HTML><body>a</body></HTML> son"
        assertEquals("<HTML><body>a</body></HTML>", MiniAppBuilder.extractHtml(raw))
    }

    @Test
    fun `trailing prose after closing html is trimmed away`() {
        val raw = "<html><body>a</body></html>\n\nBu uygulama hesap makinesidir."
        assertEquals("<html><body>a</body></html>", MiniAppBuilder.extractHtml(raw))
    }

    @Test
    fun `content without a closing html tag is rejected`() {
        assertNull(MiniAppBuilder.extractHtml("<html><body>yarım kalmış"))
        assertNull(MiniAppBuilder.extractHtml("sadece düz metin yanıtı"))
        assertNull(MiniAppBuilder.extractHtml("   "))
    }

    @Test
    fun `answer using an unlabelled fence is still parsed`() {
        val raw = "```\n<!doctype html><html><body>cevap</body></html>\n```"
        val out = MiniAppBuilder.extractHtml(raw)
        assertTrue(out!!.startsWith("<!doctype html>"))
        assertTrue(out.endsWith("</html>"))
    }
}
