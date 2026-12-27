package com.openminis.app.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-work-tool-gate-2] `ui_read`, `ui_action`, `ui_skill`, `check_agent`,
 * `evolution`, `execute_code_js` — kayıtlı ama kapıda dalı olmayan 6 araç.
 * Hepsi sınıflandırılmalı; salt-okunur olanlar ASK modunda onaysız geçmeli.
 */
class DeviceToolGatePolicyTest {

    private val gate = SecurityGateImpl().apply { setPermissionMode(PermissionMode.ASK) }

    @Test
    fun deviceToolsAreClassified() {
        assertEquals(Capability.SCREEN, gate.classify("ui_read", "{}").capability)
        assertEquals(Capability.SCREEN, gate.classify("ui_action", """{"action":"tap"}""").capability)
        assertEquals(Capability.SCREEN, gate.classify("ui_skill", """{"action":"replay"}""").capability)
        assertEquals(Capability.SYSTEM, gate.classify("check_agent", "{}").capability)
        assertEquals(Capability.SYSTEM, gate.classify("evolution", """{"action":"status"}""").capability)
        assertEquals(Capability.SYSTEM, gate.classify("execute_code_js", "{}").capability)
        for (tool in listOf("ui_read", "ui_action", "ui_skill", "check_agent", "evolution", "execute_code_js")) {
            assertEquals(Reversibility.REVERSIBLE, gate.classify(tool, "{}").reversibility)
        }
    }

    @Test
    fun readOnlyDeviceToolsAutoAllow() {
        for ((tool, args) in listOf(
            "ui_read" to "{}",
            "check_agent" to "{}",
            "evolution" to """{"action":"status"}""",
            "evolution" to """{"action":"list"}""",
            "evolution" to """{"action":"show"}""",
        )) {
            val d = gate.decide(gate.classify(tool, args), PermissionMode.ASK)
            assertTrue("$tool $args should auto allow, got $d", d is Decision.Allow)
        }
    }

    @Test
    fun sideEffectDeviceToolsNeedConfirmation() {
        for ((tool, args) in listOf(
            "ui_action" to """{"action":"tap"}""",
            "ui_skill" to """{"action":"replay"}""",
            "evolution" to """{"action":"accept"}""",
            "execute_code_js" to "{}",
        )) {
            val d = gate.decide(gate.classify(tool, args), PermissionMode.ASK)
            assertTrue("$tool $args should need confirm, got $d", d is Decision.NeedConfirm)
        }
    }
}
