package com.openminis.app.tools

import com.openminis.app.security.Decision
import com.openminis.app.security.PermissionMode
import com.openminis.app.security.SecurityGateImpl
import com.openminis.app.security.WorkToolGatePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-ekip-00-guvenlik] `team` aracı gate sınıfları + TeamPolicy tavan kuralları.
 */
class TeamToolTest {

    private val gate = SecurityGateImpl().apply { setPermissionMode(PermissionMode.ASK) }

    private fun role(name: String, tools: Set<String>) =
        CollabRoles.Role(name = name, description = "", prompt = "", tools = tools, builtin = false)

    @Test
    fun `read actions auto-allow and write actions need confirmation`() {
        for (a in TeamTool.READ_ACTIONS) {
            val d = gate.decide(gate.classify(TeamTool.NAME, """{"action":"$a"}"""), PermissionMode.ASK)
            assertTrue("$a okuma olmalı, gelen $d", d is Decision.Allow)
        }
        for (a in TeamTool.WRITE_ACTIONS) {
            val d = gate.decide(gate.classify(TeamTool.NAME, """{"action":"$a"}"""), PermissionMode.ASK)
            assertTrue("$a onay istemeli, gelen $d", d is Decision.NeedConfirm)
        }
    }

    @Test
    fun `gate registry knows team and defaults to status`() {
        assertTrue(WorkToolGatePolicy.NAMES.contains("team"))
        assertTrue(WorkToolGatePolicy.isReadOnly("team", "{}"))
        assertEquals("status", WorkToolGatePolicy.actionOf("{}", "team"))
        assertFalse(WorkToolGatePolicy.isReadOnly("team", """{"action":"dispatch"}"""))
        assertTrue(WorkToolGatePolicy.isReadOnly("team", """{"action":"triage"}"""))
    }

    @Test
    fun `tool has no session parameter - scope comes from the caller`() {
        val def = TeamTool.definition()
        assertFalse("session parametresi olmamalı", def.parameters.containsKey("session"))
        assertFalse(def.propertyOrdering?.contains("session") == true)
    }

    @Test
    fun `role ceiling blocks dispatching a broader role`() {
        val narrow = role("dar", setOf("file_read", "file_write"))
        val broad = role("geniş", setOf("file_read", "file_write", "shell_execute", "git_panel"))
        assertTrue(TeamPolicy.canDispatch(narrow, narrow))
        assertTrue(TeamPolicy.canDispatch(broad, narrow))
        assertFalse(TeamPolicy.canDispatch(narrow, broad))
    }

    @Test
    fun `role-less caller only gets base tools as its ceiling`() {
        val base = role("taban", TeamPolicy.BASE_TOOLS)
        val wide = role("geniş", TeamPolicy.BASE_TOOLS + "shell_execute")
        assertTrue(TeamPolicy.canDispatch(null, base))
        assertFalse(TeamPolicy.canDispatch(null, wide))
        assertEquals(TeamPolicy.BASE_TOOLS, TeamPolicy.allowedTools(null))
    }

    @Test
    fun `privileged tools need explicit user approval`() {
        val su = role("kök", setOf("file_read", "su", "android-shizuku-cli"))
        assertFalse(TeamPolicy.canDispatch(null, su, userApproved = false))
        assertFalse(TeamPolicy.canDispatch(role("k", setOf("file_read", "su")), su, userApproved = false))
        assertTrue(TeamPolicy.canDispatch(su, su, userApproved = true))
        assertFalse(TeamPolicy.allowedTools(su).contains("su"))
        assertTrue(TeamPolicy.allowedTools(su, userApproved = true).contains("su"))
    }

    @Test
    fun `read-only kinds drop write tools`() {
        val r = role("yazıcı", setOf("file_read", "file_write", "shell_execute"))
        val plan = TeamPolicy.effectiveTools(r, "plan")
        assertTrue(plan.contains("file_read"))
        assertFalse(plan.contains("file_write"))
        val worker = TeamPolicy.effectiveTools(r, "worker")
        assertTrue(worker.contains("file_write"))
    }

    @Test
    fun `custom role tool whitelist accepts known names and rejects unknown`() {
        val (ok, bad) = TeamPolicy.whitelistCustom(listOf("file_read", "shell_execute", "made_up_tool", " "))
        assertTrue(ok.contains("file_read"))
        assertTrue(ok.contains("shell_execute"))
        assertEquals(listOf("made_up_tool"), bad)
    }

    @Test
    fun `role lookup is case-insensitive and checks custom roles`() {
        val custom = role("Özel Rol", setOf("file_read"))
        assertNotNull(TeamPolicy.findRole("özel rol", listOf(custom)))
        assertNotNull(TeamPolicy.findRole(CollabRoles.ALL.first().name))
        assertNull(TeamPolicy.findRole("olmayan-rol-xyz"))
    }
}
