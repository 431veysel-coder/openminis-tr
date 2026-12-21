package com.openminis.app.security

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.io.File

/**
 * [T-risk-rules-single-source] Komut risk kuralları tek veri kaynağından
 * (assets/.../minis_cli/risk_rules.json) gelir. Bu test, CLI tarafının korpus
 * kararları ile Kotlin [SecurityGateImpl.classifyRisk] arasındaki ayrışmayı
 * CI'da yakalar:
 *   - deny korpusundaki komut Kotlin'de de NORMAL OLMAMALI (DANGEROUS/FATAL),
 *   - safe korpusundaki basit komutlar NORMAL kalmalı.
 */
class RiskRulesParityTest {

    private fun rulesFile(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        repeat(8) {
            val cand = File(dir, "src/main/assets/default_mount/usr/local/lib/minis_cli/risk_rules.json")
            if (cand.isFile) return cand
            val cand2 = File(dir, "src/android/app/src/main/assets/default_mount/usr/local/lib/minis_cli/risk_rules.json")
            if (cand2.isFile) return cand2
            dir = dir?.parentFile
        }
        error("risk_rules.json bulunamadı (user.dir=${System.getProperty("user.dir")})")
    }

    @Test
    fun denyCorpusIsNeverNormalInKotlinGate() {
        val gate = SecurityGateImpl()
        val json = JSONObject(rulesFile().readText())
        val corpus = json.getJSONArray("corpus")
        var checked = 0
        for (i in 0 until corpus.length()) {
            val item = corpus.getJSONObject(i)
            if (item.optString("decision") != "deny") continue
            val cmd = item.getString("cmd")
            val risk = gate.classifyRisk(cmd)
            assertNotEquals("deny korpusu Kotlin'de NORMAL kaldı: $cmd", RiskLevel.NORMAL, risk)
            checked++
        }
        assertEquals("deny korpusu boş olmamalı", true, checked > 0)
    }

    @Test
    fun safeCorpusStaysNormal() {
        val gate = SecurityGateImpl()
        val json = JSONObject(rulesFile().readText())
        val corpus = json.getJSONArray("corpus")
        for (i in 0 until corpus.length()) {
            val item = corpus.getJSONObject(i)
            if (item.optString("decision") != "safe") continue
            val cmd = item.getString("cmd")
            assertEquals("safe komutu Kotlin'de NORMAL olmalı: $cmd", RiskLevel.NORMAL, gate.classifyRisk(cmd))
        }
    }

    @Test
    fun rulesFileHasDenyAndApprovalTables() {
        val json = JSONObject(rulesFile().readText())
        assertEquals(true, json.getJSONArray("deny").length() >= 4)
        assertEquals(true, json.getJSONArray("require_approval").length() >= 4)
    }
}
