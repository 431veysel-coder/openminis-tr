package com.openminis.app.screenuse.live

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [T-canli-ekran-02-arac] Doğal dil (Türkçe) → niyet dönüşümü. Saf JVM testi.
 */
class LiveCommandParserTest {

    private fun p(s: String) = LiveCommandParser.parse(s)

    @Test
    fun `swipe directions map to swipe intents`() {
        assertEquals(LiveCommandParser.Kind.SWIPE, p("aşağı kaydır").kind)
        assertEquals("down", p("aşağı kaydır").arg)
        assertEquals("up", p("yukarı kaydır").arg)
        assertEquals("left", p("sola kaydır").arg)
        assertEquals("right", p("sağa kaydır").arg)
    }

    @Test
    fun `system keys and navigation`() {
        assertEquals(LiveCommandParser.Kind.HOME, p("ana ekran").kind)
        assertEquals(LiveCommandParser.Kind.HOME, p("ana ekrana dön").kind)
        assertEquals(LiveCommandParser.Kind.BACK, p("geri gel").kind)
        assertEquals(LiveCommandParser.Kind.RECENTS, p("son uygulamalar").kind)
        assertEquals(LiveCommandParser.Kind.STOP, p("durdur").kind)
        assertEquals(LiveCommandParser.Kind.PAUSE, p("duraklat").kind)
        assertEquals(LiveCommandParser.Kind.RESUME, p("devam et").kind)
    }

    @Test
    fun `launch resolves turkish app names through aliases`() {
        val w = p("WhatsApp'a gir")
        assertEquals(LiveCommandParser.Kind.LAUNCH, w.kind)
        assertEquals("com.whatsapp", w.arg)

        val y = p("aç YouTube")
        assertEquals(LiveCommandParser.Kind.LAUNCH, y.kind)
        assertEquals("com.google.android.youtube", y.arg)
    }

    @Test
    fun `text extraction handles colon and suffix forms`() {
        assertEquals("market", p("şunu ara: market").arg)
        assertEquals("merhaba", p("yaz: merhaba").arg)
        assertEquals("yarın gel", p("yarın gel yaz").arg)
    }

    @Test
    fun `multi step sentences become delegate`() {
        val d = p("YouTube'a gir, şu müziği aç, sonra geri gel WhatsApp'a gir")
        assertEquals(LiveCommandParser.Kind.DELEGATE, d.kind)
        assertEquals("YouTube'a gir, şu müziği aç, sonra geri gel WhatsApp'a gir", d.goal)

        val d2 = p("aşağı kaydır ve ana ekrana dön")
        assertEquals(LiveCommandParser.Kind.DELEGATE, d2.kind)
    }

    @Test
    fun `unknown sentence falls back to chat`() {
        assertEquals(LiveCommandParser.Kind.CHAT, p("bugün hava nasıl").kind)
        assertEquals(LiveCommandParser.Kind.CHAT, p("").kind)
    }
}
