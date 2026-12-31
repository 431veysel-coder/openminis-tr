package com.openminis.app.screenuse.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-canli-ekran-00-guvenlik] Eylem koruması: sınıflar, onay penceresi,
 * hız sınırı, pause ve yasak eylemler — saf JVM testi (Android yok).
 */
class LiveActionGuardTest {

    private fun ledger() = LiveActionGuard.Ledger()

    @Test
    fun `read actions pass without confirmation`() {
        val l = ledger()
        for (a in listOf("screen_read", "apps", "notifications", "stop_live", "status")) {
            val d = LiveActionGuard.decide(l, a, 1_000L)
            assertTrue("$a okunabilir olmalı", d.allowed)
            assertFalse(d.needConfirm)
        }
    }

    @Test
    fun `nav action needs confirm first then auto-for 60s`() {
        val l = ledger()
        val first = LiveActionGuard.decide(l, "tap", 1_000L)
        assertFalse(first.allowed)
        assertTrue(first.needConfirm)

        val ok = LiveActionGuard.decide(l, "tap", 1_000L, userConfirmed = true)
        assertTrue(ok.allowed)

        // 60 sn içinde ikinci tap onay istemez
        val again = LiveActionGuard.decide(l, "swipe", 30_000L)
        assertTrue(again.allowed)
        assertFalse(again.needConfirm)

        // 60 sn sonra pencere kapanır
        val expired = LiveActionGuard.decide(l, "tap", 70_000L)
        assertFalse(expired.allowed)
        assertTrue(expired.needConfirm)
    }

    @Test
    fun `write action needs confirm every time`() {
        val l = ledger()
        assertTrue(LiveActionGuard.decide(l, "text", 1_000L).needConfirm)
        assertTrue(LiveActionGuard.decide(l, "text", 1_000L, userConfirmed = true).allowed)
        val second = LiveActionGuard.decide(l, "text", 2_000L)
        assertFalse(second.allowed)
        assertTrue(second.needConfirm)
    }

    @Test
    fun `banned and unknown actions are rejected`() {
        val l = ledger()
        for (a in listOf("payment", "install", "password", "settings_write")) {
            val d = LiveActionGuard.decide(l, a, 1_000L, userConfirmed = true)
            assertFalse("$a yasak olmalı", d.allowed)
            assertFalse(d.needConfirm)
        }
        val u = LiveActionGuard.decide(l, "unknown_tool", 1_000L)
        assertFalse(u.allowed)
        assertTrue(u.reason!!.contains("bilinmeyen"))
    }

    @Test
    fun `pause blocks every action`() {
        val l = ledger()
        val d = LiveActionGuard.decide(l, "screen_read", 1_000L, paused = true)
        assertFalse(d.allowed)
        assertEquals("paused", d.reason)
        val nav = LiveActionGuard.decide(l, "tap", 1_000L, paused = true, userConfirmed = true)
        assertFalse(nav.allowed)
    }

    @Test
    fun `rate limit blocks the 31st action in a minute`() {
        val l = ledger()
        var now = 0L
        // 30 nav eylemi: ilk onay sonrası hepsi pencerede geçer (pencere 60 sn)
        assertTrue(LiveActionGuard.decide(l, "tap", now, userConfirmed = true).allowed)
        for (i in 1 until LiveActionGuard.MAX_PER_MINUTE) {
            now += 1_000L // 60 sn içinde kal
            val d = LiveActionGuard.decide(l, "tap", now)
            assertTrue("eylem $i geçmeli", d.allowed)
        }
        now += 1_000L
        val blocked = LiveActionGuard.decide(l, "tap", now)
        assertFalse(blocked.allowed)
        assertTrue(blocked.reason!!.contains("hız sınırı"))
        // pencere kaydıkça açılır
        val later = LiveActionGuard.decide(l, "tap", now + 61_000L, userConfirmed = true)
        assertTrue(later.allowed)
    }
}
