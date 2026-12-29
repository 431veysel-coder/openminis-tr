package com.openminis.app.offload

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-shizuku-sessions/audit] Oturum, iş, denetim ve hız sınırı testleri. */
class ShizukuSessionsAuditTest {

    @Test
    fun session_expires_after_idle_timeout() {
        val s = ShizukuSessionState("a", lastAtMs = 0L)
        assertTrue(ShizukuSessions.expire(mapOf("a" to s), nowMs = 130_000L).contains("a"))
        assertTrue(ShizukuSessions.expire(mapOf("a" to s), nowMs = 10_000L).isEmpty())
    }

    @Test
    fun session_cap_evicts_oldest() {
        var map = emptyMap<String, ShizukuSessionState>()
        for (i in 1..5) {
            map = ShizukuSessions.upsert(map, ShizukuSessionState("s$i", lastAtMs = i * 1000L))
        }
        assertEquals(ShizukuSessions.MAX_SESSIONS, map.size)
        assertFalse(map.containsKey("s1"))
        assertTrue(map.containsKey("s5"))
    }

    @Test
    fun cd_and_export_update_session_state() {
        val s = ShizukuSessionState("x")
        val a = ShizukuSessions.applyLine(s, "cd /sdcard/Download", 5L)
        assertEquals("/sdcard/Download", a.cwd)
        assertEquals(5L, a.lastAtMs)
        val b = ShizukuSessions.applyLine(a, "cd ..", 6L)
        assertEquals("/sdcard", b.cwd)
        val c = ShizukuSessions.applyLine(b, "export FOO=bar baz", 7L)
        assertEquals("bar baz", c.env["FOO"])
        assertEquals(s.cwd, ShizukuSessions.applyLine(s, "ls -la", 8L).cwd)
    }

    @Test
    fun jobs_reap_times_out_and_kills() {
        var jobs = ShizukuJobs.add(emptyList(), ShizukuJob("j1", "pm list packages", 0L))
        assertTrue(jobs.single().timedOut(20_000L))
        jobs = ShizukuJobs.reap(jobs, 20_000L)
        assertTrue(jobs.single().finished)
        assertEquals(-1, jobs.single().exitCode)
        jobs = ShizukuJobs.add(jobs, ShizukuJob("j2", "sleep 99", 0L))
        jobs = ShizukuJobs.kill(jobs, "j2")
        assertEquals(-2, jobs.first { it.id == "j2" }.exitCode)
        jobs = ShizukuJobs.finish(jobs, "j2", 0, "tamam")
        assertEquals("tamam", jobs.first { it.id == "j2" }.output)
    }

    @Test
    fun audit_masks_secrets_and_caps_at_200() {
        assertTrue(ShizukuAudit.mask("curl -H 'token=abc123' https://x").contains("token=***"))
        assertFalse(ShizukuAudit.mask("curl -H 'token=abc123' https://x").contains("abc123"))
        assertFalse(ShizukuAudit.mask("use sk-1234567890abcdef").contains("sk-1234567890"))
        assertTrue(ShizukuAudit.mask("https://user:pass@github.com/a/b").contains("://***@"))
        var list = emptyList<ShizukuAuditEntry>()
        for (i in 1..250) list = ShizukuAudit.append(list, ShizukuAuditEntry(i.toLong(), "cmd$i", ShizukuDecision.ALLOW))
        assertEquals(ShizukuAudit.MAX_ENTRIES, list.size)
        assertEquals("cmd250", list.last().command)
        assertEquals(5, ShizukuAudit.tail(list, 5).size)
    }

    @Test
    fun decide_and_rate_limit() {
        assertEquals(ShizukuDecision.DENY, ShizukuAudit.decide("pm list; rm -rf /"))
        assertEquals(ShizukuDecision.CONFIRM, ShizukuAudit.decide("pm uninstall com.x"))
        assertEquals(ShizukuDecision.CONFIRM, ShizukuAudit.decide("pm list packages", requiresConfirm = true))
        assertEquals(ShizukuDecision.ALLOW, ShizukuAudit.decide("pm list packages"))
        val rl = ShizukuRateLimiter(max = 2, windowMs = 1000L)
        assertTrue(rl.record(0L)); assertTrue(rl.record(10L))
        assertFalse(rl.allow(20L))
        assertEquals(980L, rl.retryAfterMs(20L))
        assertTrue(rl.allow(1200L))
    }
}
