package com.openminis.app.browser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-browser-target] Hedef, region, koordinat ölçeği, çerez bayrağı ve oturum raporu. */
class BrowserTargetPolicyTest {

    @Test
    fun target_defaults_to_user_and_accepts_ai() {
        assertEquals("user", BrowserTargetPolicy.normalizeTarget(null))
        assertEquals("user", BrowserTargetPolicy.normalizeTarget(""))
        assertEquals("user", BrowserTargetPolicy.normalizeTarget("bilinmeyen"))
        assertEquals("ai", BrowserTargetPolicy.normalizeTarget(" AI "))
        val input = BrowserActionInput.parse("""{"action":"screenshot","target":"ai"}""")
        assertEquals("ai", input?.target)
        val plain = BrowserActionInput.parse("""{"action":"screenshot"}""")
        assertEquals("user", plain?.target)
    }

    @Test
    fun region_is_clamped_into_image_bounds() {
        assertNull(BrowserTargetPolicy.clampRegion(null, 100, 100))
        assertNull(BrowserTargetPolicy.clampRegion(listOf(1, 2, 3), 100, 100))
        val r = BrowserTargetPolicy.clampRegion(listOf(80, 90, 50, 50), 100, 100)!!
        assertEquals(80, r[0]); assertEquals(90, r[1]); assertEquals(20, r[2]); assertEquals(10, r[3])
    }

    @Test
    fun ai_coordinates_are_scaled_and_cropped() {
        val p = BrowserTargetPolicy.toImagePoint(200, 100, 2f, null)
        assertEquals(100, p[0]); assertEquals(50, p[1])
        val cropped = BrowserTargetPolicy.toImagePoint(200, 100, 2f, intArrayOf(10, 10, 50, 50))
        assertEquals(40, cropped[0]); assertEquals(40, cropped[1])
    }

    @Test
    fun share_session_is_off_unless_explicitly_true() {
        assertFalse(BrowserTargetPolicy.shareSessionEnabled(null))
        assertFalse(BrowserTargetPolicy.shareSessionEnabled("false"))
        assertTrue(BrowserTargetPolicy.shareSessionEnabled("TRUE"))
    }

    @Test
    fun sensitive_fields_detected() {
        assertTrue(BrowserTargetPolicy.isSensitiveField("textbox", "password", "", "sifre", "u1"))
        assertTrue(BrowserTargetPolicy.isSensitiveField("textbox", "text", "cc-number", "kart", "u2"))
        assertTrue(BrowserTargetPolicy.isSensitiveField("", "", "one-time-code", "", "otp"))
        assertFalse(BrowserTargetPolicy.isSensitiveField("textbox", "text", "email", "eposta", "u3"))
    }

    @Test
    fun session_report_roundtrip_and_limits() {
        var r = BrowserAiSessionReport("s1", startedAtMs = 1000L, endedAtMs = 6000L)
        repeat(25) { r = BrowserAiSessionReport.step(r, "https://x/$it") }
        r = BrowserAiSessionReport.step(r, null, "hata")
        assertEquals(26, r.steps)
        assertEquals(BrowserAiSessionReport.MAX_URLS, r.urls.size)
        assertEquals("https://x/24", r.urls.last())
        assertEquals(1, r.errors.size)
        assertEquals(5L, r.durationMs() / 1000L)
        val back = BrowserAiSessionReport.fromJson(r.toJson())
        assertEquals(r, back)
        assertTrue(r.summary().contains("adım=26"))
        assertTrue(BrowserAiSessionReport.fromJson(JSONObject("{}")).urls.isEmpty())
    }
}
