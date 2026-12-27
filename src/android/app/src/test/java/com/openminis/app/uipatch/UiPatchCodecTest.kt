package com.openminis.app.uipatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-runtime-ui-patch] Derlemesiz arayüz yaması modeli testleri. */
class UiPatchCodecTest {

    @Test
    fun roundTripKeepsFields() {
        val p = UiPatch(
            id = "p1", screen = "chat", kind = "note", label = "Özet",
            icon = "bolt", action = "prompt", value = "Bu oturumu özetle",
            body = "kısa açıklama", color = "accent", order = 5,
        )
        val decoded = UiPatchCodec.decode(UiPatchCodec.encode(listOf(p)))
        assertEquals(1, decoded.size)
        assertEquals(p, decoded.single())
    }

    @Test
    fun decodeSkipsGarbageEntries() {
        val decoded = UiPatchCodec.decode("""[{"id":"a","screen":"chat","label":"X","value":"y"},"bad"]""")
        assertEquals(1, decoded.size)
        assertEquals("a", decoded.single().id)
        // eski kayıtlar yeni alanlarda varsayılan alır
        assertEquals("", decoded.single().body)
        assertEquals("default", decoded.single().color)
    }

    @Test
    fun decodeEmptyOrBrokenReturnsEmpty() {
        assertTrue(UiPatchCodec.decode("").isEmpty())
        assertTrue(UiPatchCodec.decode("not json").isEmpty())
    }

    @Test
    fun validationRejectsUnknownScreenOrEmptyLabel() {
        val base = UiPatch("", "chat", "chip", "Etiket", "spark", "prompt", "metin")
        assertTrue(base.isValid())
        assertFalse(base.copy(screen = "nowhere").isValid())
        assertFalse(base.copy(kind = "dialog").isValid())
        assertFalse(base.copy(action = "delete").isValid())
        assertFalse(base.copy(label = " ").isValid())
        assertFalse(base.copy(label = "x".repeat(121)).isValid())
        assertTrue(base.copy(screen = "settings", kind = "section", action = "none", value = "").isValid())
    }

    @Test
    fun bundleRoundTripCarriesPatchesAndTexts() {
        val p = UiPatch("p1", "git", "chip", "Derle", "play", "route", "git_panel/x", order = 1)
        val raw = UiPatchCodec.encodeBundle(listOf(p), mapOf("git_panel_changes" to "Değişikliklerim"))
        val (patches, texts) = UiPatchCodec.decodeBundle(raw)
        assertEquals(listOf(p), patches)
        assertEquals(mapOf("git_panel_changes" to "Değişikliklerim"), texts)
    }

    @Test
    fun bundleToleratesGarbage() {
        val (p, t) = UiPatchCodec.decodeBundle("bozuk")
        assertTrue(p.isEmpty())
        assertTrue(t.isEmpty())
    }
}
