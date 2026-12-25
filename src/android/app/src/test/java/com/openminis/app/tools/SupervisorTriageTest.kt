package com.openminis.app.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupervisorTriageTest {

    @Test
    fun mobileObjective_routesToMobileFeaturePlaybook() {
        val r = SupervisorTriage.route("mobil uygulamaya bildirim ekranı ekle")
        assertEquals("mobile-feature", r.playbookId)
        assertEquals("Mobil ve Platform Ekibi", r.team)
        assertTrue("Ürün Yöneticisi" in r.roles)
        assertTrue("Android Mühendisi" in r.roles)
        assertTrue("Arayüz Tasarımcısı" in r.roles)
        assertTrue("Test Mühendisi" in r.roles)
        assertTrue(r.needsSynthesis)
        assertFalse(r.needsCouncil)
    }

    @Test
    fun councilObjective_marksCouncilAndSynthesis() {
        val r = SupervisorTriage.route("konsey kararı: yatırım stratejisi değerlendirmesi")
        assertEquals("council-decision", r.playbookId)
        assertTrue(r.needsCouncil)
        assertTrue(r.needsSynthesis)
        assertEquals(SupervisorTriage.SYNTHESIZER_ROLE, r.synthesisRole)
        assertTrue(r.tier == "strong" || r.tier == "standard")
    }

    @Test
    fun debateObjective_routesToDebateTeam() {
        val r = SupervisorTriage.route("lehte ve aleyhte tartışma açalım")
        assertEquals("debate-topic", r.playbookId)
        assertTrue(r.needsDebate)
    }

    @Test
    fun difficulty_cutsLightForChoresAndStrongForHardWork() {
        val light = SupervisorTriage.route("basit bir string çevirisi yap")
        assertEquals("docs-l10n", light.playbookId)
        assertEquals("light", light.tier)

        val hard = SupervisorTriage.route("kritik güvenlik denetimi ve mimari refactor, tüm repo")
        assertEquals("security-audit", hard.playbookId)
        assertEquals("strong", hard.tier)
    }

    @Test
    fun roleTier_promotesDecidersAndDemotesClerks() {
        assertEquals("strong", SupervisorTriage.tierForRole("Konsey Başkanı", "standard"))
        assertEquals("light", SupervisorTriage.tierForRole("Konsey Kâtibi", "standard"))
        assertEquals("standard", SupervisorTriage.tierForRole("Android Mühendisi", "standard"))
        assertEquals("strong", SupervisorTriage.tierForRole("Karar Hakemi", "standard", voting = true))
        assertEquals("light", SupervisorTriage.tierForRole("Çeviri Uzmanı", "light"))
    }

    @Test
    fun hint_carriesPlaybookTeamAndRoles() {
        val r = SupervisorTriage.route("mobil özellik geliştirilecek")
        val h = r.hint()
        assertTrue(h.contains("mobile-feature"))
        assertTrue(h.contains("Android Mühendisi"))
        assertTrue(h.contains("Sentezci"))
    }

    @Test
    fun synthesis_separatesOpenItemsConflictsAndConsensus() {
        val merged = SupervisorSynthesis.merge(
            "Karar",
            listOf(
                SupervisorSynthesis.Contribution("Stratejist", "Plan A"),
                SupervisorSynthesis.Contribution("Risk", "", ok = false, reason = "veri yok"),
                SupervisorSynthesis.Contribution("Hukuk", "Plan A uygun", conflicts = listOf("maliyet itirazı")),
            ),
        )
        assertEquals(2, merged.okCount)
        assertEquals(1, merged.openItems.size)
        assertEquals(1, merged.conflicts.size)
        val md = SupervisorSynthesis.render(merged)
        assertTrue(md.contains("Açık kalanlar"))
        assertTrue(md.contains("Risk"))
        assertTrue(md.contains("maliyet itirazı"))
        assertTrue(md.contains("Plan A"))
    }
}
