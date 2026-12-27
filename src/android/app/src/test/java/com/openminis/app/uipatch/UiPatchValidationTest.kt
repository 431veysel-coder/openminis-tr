package com.openminis.app.uipatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tur 4b: `UiPatch` doğrulama kuralları ve ikon izin listesi ↔ katalog
 * uyumu. `UiPatch.ICONS` elle tutulan bir kopya; katalogla ayrışırsa model
 * doğrulamadan geçen ama yanlış/boş simge çizen yamalar üretilir.
 */
class UiPatchValidationTest {

    private fun patch(
        id: String = "p1",
        screen: String = "chat",
        kind: String = "chip",
        label: String = "Etiket",
        action: String = "prompt",
        value: String = "merhaba",
    ) = UiPatch(id = id, screen = screen, kind = kind, label = label, icon = "bolt", action = action, value = value)

    @Test
    fun `valid patch passes and unknown dimensions fail`() {
        assertTrue(patch().isValid())
        assertFalse(patch(screen = "bilinmeyen").isValid())
        assertFalse(patch(kind = "kart").isValid())
        assertFalse(patch(action = "shell").isValid())
        assertFalse(patch(label = "   ").isValid())
        assertFalse(patch(label = "x".repeat(121)).isValid())
        assertFalse(patch(value = "x".repeat(4001)).isValid())
    }

    @Test
    fun `wildcard screen and every declared kind are accepted`() {
        for (kind in UiPatch.KINDS) assertTrue("kind: $kind", patch(kind = kind).isValid())
        assertTrue(patch(screen = "*").isValid())
        for (s in UiPatch.SCREENS) assertTrue("screen: $s", patch(screen = s).isValid())
    }

    @Test
    fun `icon allowlist matches the rendered icon catalog`() {
        assertEquals(
            "UiPatch.ICONS ile UiPatchIcons.NAMES ayrışmış — tek kaynağı kullanın",
            UiPatchIcons.NAMES.toSet(),
            UiPatch.ICONS.toSet(),
        )
    }

    @Test
    fun `every allowlisted icon resolves from the catalog and unknown falls back to spark`() {
        for (name in UiPatch.ICONS) {
            assertTrue("katalogda yok: $name", UiPatchIcons.MAP.containsKey(name))
            assertTrue(UiPatchIcons.forKey(name) === UiPatchIcons.MAP[name])
        }
        assertEquals(UiPatchIcons.MAP["spark"], UiPatchIcons.forKey("olmayan-ad"))
    }
}
