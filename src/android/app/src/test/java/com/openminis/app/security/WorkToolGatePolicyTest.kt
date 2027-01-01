package com.openminis.app.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-work-tool-gate] `git_task`, `git_prep`, `app_map`, `ui_patch` araçları
 * `SecurityGateImpl` tarafından tanınmalı (UNKNOWN/IRREVERSIBLE değil) ve
 * salt-okunur eylemleri ASK modunda onaysız geçmeli.
 */
class WorkToolGatePolicyTest {

    private val gate = SecurityGateImpl().apply { setPermissionMode(PermissionMode.ASK) }

    @Test
    fun allFourToolsAreClassifiedNotUnknown() {
        for ((tool, action) in listOf(
            "git_task" to "list",
            "git_prep" to "status",
            "app_map" to "overview",
            "ui_patch" to "list",
        )) {
            val cmd = gate.classify(tool, """{"action":"$action"}""")
            assertEquals("$tool capability", Capability.FS, cmd.capability)
            assertEquals("$tool reversibility", Reversibility.REVERSIBLE, cmd.reversibility)
        }
    }

    @Test
    fun readActionsAutoAllowInAskMode() {
        for ((tool, action) in listOf(
            "git_task" to "list",
            "git_task" to "status",
            "git_prep" to "status",
            "git_prep" to "gate",
            "app_map" to "overview",
            "app_map" to "search",
            "app_map" to "screen",
            "ui_patch" to "list",
            "ui_patch" to "texts",
        )) {
            val d = gate.decide(gate.classify(tool, """{"action":"$action"}"""), PermissionMode.ASK)
            assertTrue("$tool/$action should auto allow, got $d", d is Decision.Allow)
        }
    }

    @Test
    fun writeActionsNeedConfirmation() {
        for ((tool, action) in listOf(
            "git_task" to "submit",
            "git_task" to "cancel",
            "git_prep" to "set",
            "app_map" to "edit",
            "app_map" to "reset",
            "ui_patch" to "add",
            "ui_patch" to "clear",
        )) {
            val d = gate.decide(gate.classify(tool, """{"action":"$action"}"""), PermissionMode.ASK)
            assertTrue("$tool/$action should need confirm, got $d", d is Decision.NeedConfirm)
        }
    }

    @Test
    fun defaultActionsAreReadOnly() {
        assertTrue(WorkToolGatePolicy.isReadOnly("git_task", "{}"))
        assertTrue(WorkToolGatePolicy.isReadOnly("git_prep", "{}"))
        assertTrue(WorkToolGatePolicy.isReadOnly("app_map", "{}"))
        assertTrue(WorkToolGatePolicy.isReadOnly("ui_patch", "{}"))
        assertFalse(WorkToolGatePolicy.isReadOnly("git_task", """{"action":"submit"}"""))
    }

    // [T-miniapp-platform-gate] The platform tool used to fall into the
    // UNKNOWN/IRREVERSIBLE fallback, so even `list` asked for confirmation.
    @Test
    fun miniappPlatformReadActionsAutoAllow() {
        for (action in listOf(
            "docs", "list", "get", "test", "samples", "stats", "logs",
            "permissions", "bus_poll",
        )) {
            val cmd = gate.classify("miniapp_platform", """{"action":"$action"}""")
            assertEquals("$action capability", Capability.FS, cmd.capability)
            assertEquals("$action reversibility", Reversibility.REVERSIBLE, cmd.reversibility)
            val d = gate.decide(cmd, PermissionMode.ASK)
            assertTrue("miniapp_platform/$action should auto allow, got $d", d is Decision.Allow)
        }
    }

    @Test
    fun miniappPlatformWriteActionsNeedConfirmation() {
        for (action in listOf(
            "create", "update", "install", "install_url", "uninstall",
            "clear_data", "enable", "disable", "suspend", "configure",
            "export", "import_data", "export_data", "rollback", "run_background",
        )) {
            val cmd = gate.classify("miniapp_platform", """{"action":"$action"}""")
            assertFalse("$action must not be read-only", WorkToolGatePolicy.isReadOnly("miniapp_platform", """{"action":"$action"}"""))
            val d = gate.decide(cmd, PermissionMode.ASK)
            assertTrue("miniapp_platform/$action should need confirm, got $d", d is Decision.NeedConfirm)
        }
    }

    @Test
    fun miniappPlatformDefaultActionIsReadOnly() {
        assertTrue(WorkToolGatePolicy.isReadOnly("miniapp_platform", "{}"))
        assertFalse(WorkToolGatePolicy.isReadOnly("miniapp_platform", """{"action":"install_url"}"""))
    }
}
