package com.openminis.app.offload

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-shizuku-health] Yükseltme katmanı seçimi, ipuçları, deneme istatistiği. */
class ShizukuHealthTest {

    @Test
    fun best_tier_prefers_root_then_granted_shizuku() {
        assertEquals(PrivilegeTier.ROOT, PrivilegeSnapshot(rootAvailable = true).bestTier())
        assertEquals(
            PrivilegeTier.SHIZUKU,
            PrivilegeSnapshot(shizukuInstalled = true, shizukuRunning = true, shizukuGranted = true).bestTier(),
        )
        assertEquals(
            PrivilegeTier.NONE,
            PrivilegeSnapshot(shizukuInstalled = true, shizukuRunning = true, shizukuGranted = false).bestTier(),
        )
        assertEquals(PrivilegeTier.NONE, PrivilegeSnapshot().bestTier())
    }

    @Test
    fun hint_tracks_first_missing_step() {
        assertTrue(PrivilegeSnapshot(rootAvailable = true).hint().contains("Root"))
        assertTrue(PrivilegeSnapshot().hint().contains("kurulu değil"))
        assertTrue(PrivilegeSnapshot(shizukuInstalled = true).hint().contains("çalışmıyor"))
        assertTrue(PrivilegeSnapshot(shizukuInstalled = true, shizukuRunning = true).hint().contains("izin"))
        assertEquals("Shizuku hazır.", PrivilegeSnapshot(shizukuInstalled = true, shizukuRunning = true, shizukuGranted = true).hint())
    }

    @Test
    fun summary_mentions_each_state() {
        assertTrue(PrivilegeSnapshot().summary.contains("root=yok"))
        assertTrue(PrivilegeSnapshot(rootAvailable = true).summary.contains("root=var"))
        assertTrue(PrivilegeSnapshot(shizukuInstalled = true).summary.contains("durmuş"))
        assertTrue(PrivilegeSnapshot(shizukuInstalled = true, shizukuRunning = true, shizukuGranted = true).summary.contains("hazır"))
    }

    @Test
    fun attempt_stats_use_sliding_window() {
        val attempts = (1..30).map { PrivilegeAttempt(ok = it % 2 == 0, atMs = it.toLong(), error = if (it % 2 == 1) "e$it" else "") }
        val s = summarizeAttempts(attempts, window = 10)
        assertEquals(10, s.attempts)
        assertEquals(5, s.successes)
        assertEquals(0.5, s.successRate(), 1e-9)
        assertEquals("e29", s.lastError)
        assertEquals(30L, s.lastAtMs)
        assertEquals(0.0, summarizeAttempts(emptyList()).successRate(), 0.0)
    }

    @Test
    fun error_explanation_maps_common_messages() {
        assertEquals("Shizuku izni verilmemiş", explainPrivilegeError("java.lang.SecurityException: Permission denied"))
        assertTrue(explainPrivilegeError("service not running").contains("çalışmıyor"))
        assertTrue(explainPrivilegeError("su: not found").contains("Root"))
        assertTrue(explainPrivilegeError("command timed out").contains("zaman aşımı"))
        assertEquals("Bilinmeyen yükseltme hatası", explainPrivilegeError(""))
        assertEquals("özel hata", explainPrivilegeError("özel hata\nikinci satır"))
    }
}
