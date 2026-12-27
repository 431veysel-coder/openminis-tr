package com.openminis.app.uipatch

import com.openminis.app.ProductionSources
import com.openminis.app.ui.theme.m3Icon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tur 3 P2: UiPatch ikon kataloğu ↔ M3Icons eşleme kapısı.
 *
 * `UiPatchIcons.MAP` Filled Material ikonları doğrudan kullanır. Dinamik renk
 * (Material You) açıkken bu ikonların Outlined eşleri olmalı; yoksa uygulama
 * içi diğer ikonlar gibi biçim değiştirmez. Katalog 40+ simge sunduğu için
 * yeni simge eklerken `M3Icons.iconPairs`'e çift eklemeyi bu kapı zorunlu
 * kılar.
 */
class UiPatchCatalogTest {

    @Test
    fun `catalog is non-empty with lowercase unique keys`() {
        assertTrue(UiPatchIcons.MAP.isNotEmpty())
        assertTrue(UiPatchIcons.NAMES.size >= 40)
        assertEquals(UiPatchIcons.MAP.size, UiPatchIcons.NAMES.toSet().size)
        assertTrue(UiPatchIcons.NAMES.all { it.isNotBlank() && it == it.lowercase() })
    }

    @Test
    fun `unknown key falls back to spark`() {
        assertEquals(UiPatchIcons.MAP["spark"], UiPatchIcons.forKey("no-such-icon"))
        assertEquals(UiPatchIcons.MAP["bolt"], UiPatchIcons.forKey("bolt"))
    }

    @Test
    fun `every catalog icon has an M3Icons Filled-Outlined pair`() {
        val iconsSource = ProductionSources.read("uipatch/UiPatchIcons.kt")
        val m3Source = ProductionSources.read("ui/theme/M3Icons.kt")
        val used = Regex("""Icons\.Filled\.([A-Za-z0-9_]+)""").findAll(iconsSource)
            .map { it.groupValues[1] }.toSortedSet()
            .filter { it != "AutoAwesome" } // fallback: katalog dışı, eşi zaten var
        val pairs = Regex("""Icons\.Filled\.([A-Za-z0-9_]+)\s+to\s+Icons\.Outlined\.""")
            .findAll(m3Source).map { it.groupValues[1] }.toSet()
        val missing = used.filter { it !in pairs }
        assertTrue(
            "UiPatchIcons'ta kullanılan ama M3Icons.iconPairs'te karşılığı olmayan " +
                "Filled ikonlar (dynamic-color eşlemesi için çift ekleyin): $missing",
            missing.isEmpty(),
        )
    }

    @Test
    fun `m3Icon swaps a catalog icon when dynamic color is active`() {
        val bolt = UiPatchIcons.forKey("bolt")
        val dynamic = m3Icon(bolt, dynamicActive = true)
        val static = m3Icon(bolt, dynamicActive = false)
        assertTrue("bolt dinamik modda Outlined eşine değişmeli", dynamic !== bolt)
        assertFalse("statik modda kimlik korunmalı", static !== bolt)
    }
}
