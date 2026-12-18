package com.openminis.app.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-mindmap-team-import] mind-map → org structure parser. */
class MindMapTeamImportTest {

    @Test
    fun mermaidMindmapParsesRoomAndMembers() {
        val map = """
            mindmap
              root((Ürün Ekibi))
                PM[Ürün Yöneticisi]
                Architect[Yazılım Mimarı]
                Dev[Mühendis]
                QA[Test Mühendisi]
        """.trimIndent()
        val team = MindMapTeamImport.parse(map)
        assertNotNull(team)
        assertEquals("Ürün Ekibi", team!!.roomName)
        assertEquals(4, team.members.size)
        assertEquals("Ürün Yöneticisi", team.members[0].name)
        assertTrue("mermaid duty should have been extracted", team.members[0].description.isNotEmpty())
    }

    @Test
    fun plainIndentedTreeParses() {
        val tree = """
            Ürün Ekibi
              Ürün Yöneticisi — gereksinimi tanımlar, önceliklendirir
              Yazılım Mimarı
              Mühendis
        """.trimIndent()
        val team = MindMapTeamImport.parse(tree)
        assertNotNull(team)
        assertEquals("Ürün Ekibi", team!!.roomName)
        assertEquals(3, team.members.size)
        assertEquals("gereksinimi tanımlar, önceliklendirir", team.members[0].description)
    }

    @Test
    fun subTeamBecomesUnitWithLead() {
        val map = """
            mindmap
              root((Şirket))
                ArGe[Ar-Ge Merkezi]
                  FE[Ön Yüz Mühendisi]
                  BE[Arka Uç Mühendisi]
                Ops[Operasyon]
        """.trimIndent()
        val team = MindMapTeamImport.parse(map)
        assertNotNull(team)
        assertEquals(4, team!!.members.size)
        val lead = team.members.first { it.name == "Ar-Ge Merkezi" }
        assertTrue(lead.isSubTeamLead)
        assertEquals("", lead.unit)
        val fe = team.members.first { it.name == "Ön Yüz Mühendisi" }
        assertEquals("Ar-Ge Merkezi", fe.unit)
    }

    @Test
    fun missingDutyGetsDeterministicFallback() {
        val team = MindMapTeamImport.parse("Ekip\n  QA\n  İçerik")
        assertNotNull(team)
        val qa = team!!.members.find { it.name == "QA" }
        assertNotNull(qa)
        assertTrue("QA fallback should mention kalite", qa!!.description.contains("kalite"))
        val content = team.members.find { it.name == "İçerik" }
        assertTrue(content!!.description.isNotBlank())
    }

    @Test
    fun emptyOrNoMembersReturnsNull() {
        assertNull(MindMapTeamImport.parse(""))
        assertNull(MindMapTeamImport.parse("onlyroot"))
        assertNull(MindMapTeamImport.parse("   \n  "))
    }

    @Test
    fun doubleParenthesisDutyIsExtracted() {
        val map = "mindmap\n  root((Navy))\n    CO[Komutan]"
        val team = MindMapTeamImport.parse(map)
        assertNotNull(team)
        assertEquals("Navy", team!!.roomName)
        assertEquals(1, team.members.size)
    }

    @Test
    fun defaultDutyIsKeywordAware() {
        assertTrue(MindMapTeamImport.defaultDuty("Test Mühendisi").contains("kalite"))
        assertTrue(MindMapTeamImport.defaultDuty("Ürün Yöneticisi").contains("Gereksinim"))
        assertTrue(MindMapTeamImport.defaultDuty("Yazılım Mimarı").contains("tasarım"))
        assertFalse(MindMapTeamImport.defaultDuty("Bilinmeyen Rol").isBlank())
    }
}