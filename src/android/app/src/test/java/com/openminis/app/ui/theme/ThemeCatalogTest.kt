package com.openminis.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tur 2 P1: tema kataloğu sözleşmesi — id tekilliği, varsayılan çözüm,
 * açık/koyu şemaların ayrışması. UI yok, saf veri.
 */
class ThemeCatalogTest {

    @Test
    fun `ids are unique and default resolves to teal`() {
        val ids = ThemeCatalog.ALL.map { it.id }
        assertEquals("tema id'leri tekil olmalı", ids.size, ids.toSet().size)
        assertTrue(ThemeCatalog.DEFAULT_ID in ids)
        assertEquals(ThemeCatalog.DEFAULT_ID, ThemeCatalog.TEAL.id)
    }

    @Test
    fun `unknown or null id falls back to the default theme`() {
        assertEquals(ThemeCatalog.TEAL, ThemeCatalog.byId(null))
        assertEquals(ThemeCatalog.TEAL, ThemeCatalog.byId(""))
        assertEquals(ThemeCatalog.TEAL, ThemeCatalog.byId("does-not-exist"))
        assertEquals(ThemeCatalog.OLED, ThemeCatalog.byId("oled"))
    }

    @Test
    fun `every theme has distinct light and dark surfaces`() {
        for (p in ThemeCatalog.ALL) {
            assertNotEquals("${p.id}: açık/koyu yüzey aynı olamaz", p.light.surface, p.dark.surface)
            assertNotEquals("${p.id}: açık/koyu birincil renk aynı olamaz", p.light.primary, p.dark.primary)
            assertFalse("${p.id}: etiket boş", p.label.isBlank())
        }
    }

    @Test
    fun `theme labels and ids differ from one another`() {
        assertEquals(ThemeCatalog.ALL.size, ThemeCatalog.ALL.map { it.label }.toSet().size)
    }
}
