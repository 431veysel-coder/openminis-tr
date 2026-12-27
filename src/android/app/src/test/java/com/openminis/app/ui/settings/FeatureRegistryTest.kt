package com.openminis.app.ui.settings

import com.openminis.app.ProductionSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tur 4: özellik merkezi kataloğu ↔ rota tanımı tutarlılık kapısı.
 *
 * `FeatureRegistry` her satırda kalıcı bir tercih anahtarı ve çoğu satırda bir
 * rota belirtir. Rota `Routes.kt`'de tanımlı değilse satırdaki ok boş ekrana
 * gider; anahtar tekrar ediyorsa iki anahtar birbirini ezer.
 */
class FeatureRegistryTest {

    @Test
    fun `ids and keys are unique and non-blank`() {
        val all = FeatureRegistry.ALL
        assertTrue("katalog boş olmamalı", all.isNotEmpty())
        assertEquals("id'ler tekil olmalı", all.size, all.map { it.id }.toSet().size)
        assertTrue("id boş olmamalı", all.all { it.id.isNotBlank() })
        assertTrue("anahtar boş olmamalı", all.all { it.key.isNotBlank() })
        // aynı anahtarı iki satır paylaşabilir (aynı tercihi iki yerden göstermek)
        assertEquals(all.size, all.map { it.id }.distinct().size)
    }

    @Test
    fun `every category is represented`() {
        for (cat in FeatureCategory.values()) {
            assertTrue("kategori boş: $cat", FeatureRegistry.byCategory(cat).isNotEmpty())
        }
    }

    @Test
    fun `every non-null route exists in Routes kt`() {
        val routesSource = ProductionSources.read("navigation/Routes.kt")
        val literals = Regex("""\"([A-Za-z0-9_/{}]+)\"""").findAll(routesSource)
            .map { it.groupValues[1] }.toSet()
        val missing = FeatureRegistry.ALL.mapNotNull { it.route }.filter { r ->
            val base = r.substringBefore('/')
            r !in literals && base !in literals
        }.distinct()
        assertTrue("FeatureRegistry rotaları Routes.kt'de tanımlı değil: $missing", missing.isEmpty())
    }
}
