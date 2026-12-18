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
}
