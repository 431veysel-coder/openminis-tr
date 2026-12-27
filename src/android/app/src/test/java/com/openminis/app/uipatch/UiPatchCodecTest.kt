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
            id = "p1", screen = "chat", kind = "chip", label = "Özet",
            icon = "bolt", action = "prompt", value = "Bu oturumu özetle", order = 5,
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
        assertFalse(base.copy(screen = "settings").isValid())
        assertFalse(base.copy(kind = "dialog").isValid())
        assertFalse(base.copy(action = "delete").isValid())
        assertFalse(base.copy(label = " ").isValid())
        assertFalse(base.copy(label = "x".repeat(41)).isValid())
    }
}
