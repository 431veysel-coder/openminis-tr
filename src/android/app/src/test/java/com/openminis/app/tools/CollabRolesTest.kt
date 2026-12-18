package com.openminis.app.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CollabRolesTest {

    @Test
    fun catalogLookupIsCaseInsensitive() {
        val role = CollabRoles.byName("Ürün Yöneticisi")
        assertNotNull(role)
        assertEquals(role, CollabRoles.byName("Ürün Yöneticisi"))
        assertNull(CollabRoles.byName("Android reviewer"))
        assertNull(CollabRoles.byName(""))
    }

    @Test
    fun productManagerCardHasRoutingAndDontDo() {
        val prompt = CollabRoles.promptFor("Ürün Yöneticisi")!!
        assertTrue(prompt.contains("Neye odaklanırsın"))
        assertTrue(prompt.contains("Ne ile ilgilenmezsin"))
        assertTrue(prompt.contains("Ne zaman konuşmazsın"))
        assertTrue(prompt.contains("@Yazılım Mimarı"))
        assertFalse(prompt.contains("invoke_skill"))
    }

    @Test
    fun architectGetsShellButSecretaryDoesNot() {
        assertTrue("shell_execute" in CollabRoles.toolsFor("Yazılım Mimarı")!!)
        assertFalse("shell_execute" in CollabRoles.toolsFor("Sekreter Asistan")!!)
        assertTrue("file_write" in CollabRoles.toolsFor("Sekreter Asistan")!!)
    }

    @Test
    fun filterToolsIntersectsRoleWhitelist() {
        val tools = AgentTools.makeAgentTools(
            supportsImageInput = false,
            visionGroupConfigured = false,
            memoryEnabled = true,
            subAgentEnabled = true,
        )
        val filtered = SubAgentKind.filterTools(SubAgentKind.WORKER, tools, "Ürün Yöneticisi")
        val names = filtered.map { it.name }.toSet()
        assertTrue("file_read" in names)
        assertTrue("file_write" in names)
        assertFalse("shell_execute" in names)
        assertFalse("cronjob" in names)
        assertFalse("spawn_agent" in names)
    }

    @Test
    fun importTeamFromMindMapGeneratesCustomRoles() {
        val roles = CollabRoles.importTeamFromMindMap(
            """
            mindmap
              root((Ürün Ekibi))
                PM[Ürün Yöneticisi]
                QA[Test Mühendisi]
                Stajyer[Stajyer]
            """.trimIndent(),
        )
        assertEquals(3, roles.size)
        val pm = roles.first { it.name == "Ürün Yöneticisi" }
        assertFalse("imported roles are customs, not builtins", pm.builtin)
        assertNotNull("builtin reuse: Ürün Yöneticisi keeps its catalog prompt", pm.prompt)
        assertTrue("Ürün Yöneticisi is a writer role", pm.tools.contains("file_write"))
        val qa = roles.first { it.name == "Test Mühendisi" }
        assertTrue("Test Mühendisi gets builder tools", qa.tools.contains("shell_execute"))
        val intern = roles.first { it.name == "Stajyer" }
        assertTrue("unknown role gets a synthesized prompt", intern.prompt.contains(intern.name))
    }

    @Test
    fun importTeamFromMindMapReturnsEmptyForNonMap() {
        assertTrue(CollabRoles.importTeamFromMindMap("not a mind map at all").isEmpty())
        assertTrue(CollabRoles.importTeamFromMindMap("").isEmpty())
    }

    @Test
    fun mergeImportedCustomReplacesNamesCaseInsensitivelyAndKeepsOthers() {
        val existing = listOf(
            CollabRoles.Role("QA", "old", "old prompt", setOf("file_read"), builtin = false),
            CollabRoles.Role("Reviewer", "keep", "keep prompt", setOf("file_read"), builtin = false),
        )
        val imported = listOf(
            CollabRoles.Role("qa", "new", "new prompt", setOf("file_write"), builtin = false),
            CollabRoles.Role("Engineer", "new role", "engineer prompt", setOf("shell_execute"), builtin = false),
        )

        val merged = CollabRoles.mergeImportedCustom(existing, imported)
        assertEquals(listOf("Reviewer", "qa", "Engineer"), merged.map { it.name })
        assertEquals("new prompt", merged.first { it.name == "qa" }.prompt)
    }

    @Test
    fun duplicateMindMapMemberNamesProduceOnlyOneRole() {
        val roles = CollabRoles.importTeamFromMindMap(
            "Team\n  QA\n  QA",
        )
        assertEquals(1, roles.size)
    }

    @Test
    fun catalogHasManyCategoriesAndRoles() {
        assertTrue("en az 25 kategori beklenir", CollabRoles.TEAMS.size >= 25)
        assertTrue("en az 121 rol beklenir", CollabRoles.ALL.size >= 121)
        assertEquals(CollabRoles.ALL.size, CollabRoles.ALL.map { it.name }.toSet().size)
        assertTrue(CollabRoles.categoryNames().contains("Ajan Orkestrasyon Ekibi"))
    }

    @Test
    fun everyRoleBelongsToACategoryAndHasLinks() {
        for (role in CollabRoles.ALL) {
            val category = CollabRoles.categoryOf(role.name)
            assertTrue("${role.name} kategori dışı", category != "Özel Roller")
            val link = CollabRoles.linkOf(role.name)
            assertNotNull("${role.name} için ilişki kaydı yok", link)
            assertTrue("${role.name} alt ajansız", link!!.subAgents.isNotEmpty())
            assertTrue("${role.name} bağlantısız", link.collaborators.isNotEmpty())
            assertFalse("${role.name} kendine bağlantılı", link.collaborators.contains(role.name))
        }
    }

    @Test
    fun categoryLeadHasMembersAsSubAgentsAndMemberHasLeadAsParent() {
        val lead = "Veritabanı Yöneticisi"
        assertNull(CollabRoles.parentOf(lead))
        val subs = CollabRoles.subAgentsOf(lead)
        assertTrue(subs.contains("Şema Tasarımcısı"))
        assertTrue(subs.contains("Sorgu İyileştirme Uzmanı"))

        val member = "Şema Tasarımcısı"
        assertEquals(lead, CollabRoles.parentOf(member))
        assertTrue(CollabRoles.subAgentsOf(member).contains("Kâşif"))
    }

    @Test
    fun enhancedPromptCarriesSubAgentsAndCollaborators() {
        val prompt = CollabRoles.promptFor("Ürün Yöneticisi")!!
        assertTrue(prompt.contains("Bağlantıların (çoklu ajan grafiği)"))
        assertTrue(prompt.contains("Alt ajanların"))
        assertTrue(prompt.contains("Çoklu ajan bağlantıların"))
    }

    @Test
    fun marketIntelligenceTeamCoversAllRequestedMarkets() {
        val categories = CollabRoles.categoryNames()
        assertTrue(categories.contains("Piyasa Tarama ve Fırsat Ekibi"))
        assertTrue(categories.contains("Teknik Analiz ve Senaryo Ekibi"))
        assertTrue(categories.contains("Haber, Duygu ve Zincir Üstü Ekibi"))
        assertTrue(categories.contains("Sanal Cüzdan ve Risk Ekibi"))
        for (role in listOf(
            "Piyasa Tarayıcısı", "Kripto Piyasa Analisti", "Hisse Analisti",
            "Döviz ve Emtia Analisti", "ETF Analisti", "Memecoin Avcısı",
            "Altcoin Avcısı", "Airdrop Avcısı", "NFT Piyasa Analisti",
            "Mum ve Grafik Analisti", "Senaryo Üretici", "Simülasyon Analisti",
            "Tahmin Hakemi", "Haber Tarayıcı", "Duygu Analisti",
            "Zincir Üstü Analisti", "Sanal Cüzdan Yöneticisi",
            "Sanal İşlem Uygulayıcı", "Piyasa Risk Yöneticisi",
            "Performans ve Dürüstlük Denetleyicisi",
        )) {
            val r = CollabRoles.byName(role)
            assertNotNull("rol bulunamadı: $role", r)
            assertTrue("$role katalog dışı kategoride", CollabRoles.categoryOf(role) != "Özel Roller")
        }
        assertTrue(CollabRoles.subAgentsOf("Sanal Cüzdan Yöneticisi").contains("Sanal İşlem Uygulayıcı"))
        assertTrue(CollabRoles.collaboratorsOf("NFT Piyasa Analisti").contains("Airdrop Avcısı"))
    }

    @Test
    fun councilAndDebateTeamsExistAndAreCallableByName() {
        assertTrue(CollabRoles.categoryNames().contains("Konsey Ekibi"))
        assertTrue(CollabRoles.categoryNames().contains("Tartışma Ekibi"))
        assertTrue(CollabRoles.isTeamName("Konsey Ekibi"))
        assertTrue(CollabRoles.isTeamName("Tartışma Ekibi"))
        assertTrue(CollabRoles.isTeamName("Konsey")) // kısa ad da kabul
        assertFalse(CollabRoles.isTeamName("Ürün Yöneticisi"))

        val council = CollabRoles.teamRoleNames("Konsey Ekibi")
        val debate = CollabRoles.teamRoleNames("Tartışma Ekibi")
        assertEquals(8, council.size)
        assertEquals(8, debate.size)
        assertTrue(council.contains("Konsey Başkanı"))
        assertTrue(council.contains("Finans Danışmanı"))
        assertEquals("Konsey Başkanı", CollabRoles.leadOfCategory("Konsey Ekibi")?.name)
        assertEquals("Tartışma Başkanı", debate.first())
        assertTrue(debate.contains("Savunucu"))
        assertTrue(debate.contains("Karşı Görüş Savunucusu"))
        assertTrue(debate.contains("Karar Hakemi"))

        for (name in council + debate) {
            val r = CollabRoles.byName(name)
            assertNotNull("rol bulunamadı: $name", r)
            assertTrue("$name bağlantısız", CollabRoles.collaboratorsOf(name).isNotEmpty())
            assertTrue("$name alt ajansız", CollabRoles.subAgentsOf(name).isNotEmpty())
        }
    }
}
