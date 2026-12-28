package com.openminis.app.ui

import com.openminis.app.ProductionSources
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-nested-scroll-guard] SettingsScaffold içeriği kendi başına `verticalScroll`
 * ile sarılıdır (`scrollable = true` varsayılanı). İçine ikinci bir sınırsız
 * dikey kaydırma (verticalScroll veya LazyColumn) koyan ekran açılışta şu
 * çökmeyi üretir:
 *
 *   IllegalStateException: Vertically scrollable component was measured with
 *   an infinity maximum height constraints
 *
 * 2026-12-28'de TerminalLanesScreen, DesignModeScreen, FeatureHubScreen,
 * MiniAppDrawerScreen ve SkillsManagementScreen bu yüzden açılmıyordu.
 */
class NoNestedScrollGuardTest {

    /** `src[idx] == '('` olan çağrının parantezini kapatıp ardından gelen `{...}` bloğunu döner. */
    private fun contentBlock(src: String, openParen: Int): String {
        var depth = 0
        var i = openParen
        while (i < src.length) {
            when (src[i]) {
                '(' -> depth++
                ')' -> if (--depth == 0) break
            }
            i++
        }
        val start = src.indexOf('{', i)
        if (start < 0) return ""
        depth = 0
        var k = start
        while (k < src.length) {
            when (src[k]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return src.substring(start, k + 1)
            }
            k++
        }
        return ""
    }

    @Test
    fun `no SettingsScaffold screen nests an unbounded vertical scroll`() {
        val offenders = mutableListOf<String>()
        for (f in ProductionSources.allKotlinFiles()) {
            if (!f.path.replace('\\', '/').contains("/ui/")) continue
            if (f.name == "SettingsComponents.kt") continue // scaffold'ın kendisi
            val src = f.readText()
            if ("SettingsScaffold(" !in src) continue
            if (src.contains("scrollable = false")) continue
            var from = 0
            while (true) {
                val i = src.indexOf("SettingsScaffold(", from)
                if (i < 0) break
                from = i + 1
                if (src.substring(0, i).trimEnd().endsWith("import")) continue
                val blk = contentBlock(src, i + "SettingsScaffold".length)
                if (blk.isEmpty()) continue
                val nested = blk.contains(".verticalScroll(") || blk.contains("LazyColumn(")
                val bounded = blk.contains("heightIn(max =")
                if (nested && !bounded) { offenders.add(f.name) }
            }
        }
        assertTrue(
            "SettingsScaffold içeriğine sınırsız dikey kaydırma eklenmiş ekranlar " +
                "(açılışta crash — ya scroll'u kaldır ya scrollable = false ver): " + offenders.distinct().sorted(),
            offenders.isEmpty(),
        )
    }
}
