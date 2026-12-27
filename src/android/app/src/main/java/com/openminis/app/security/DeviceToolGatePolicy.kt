package com.openminis.app.security

import org.json.JSONObject

/**
 * [T-work-tool-gate-2] `AgentTools`'a kayıtlı olup `SecurityGateImpl.classify`
 * içinde dalı olmayan kalan araçlar (tarama: 47 kayıtlı araçtan 6'sı).
 *
 *   - `ui_read`  → ekran dökümü (salt okunur)  → SCREEN + REVERSIBLE, otomatik izin
 *   - `ui_action` → ekranda dokunma/yazma      → SCREEN + REVERSIBLE, onay sorar
 *   - `ui_skill` → kayıtlı senaryoyu oynatır    → SCREEN + REVERSIBLE, onay sorar
 *   - `check_agent` → alt ajan dalgalarını okur → SYSTEM + REVERSIBLE, otomatik izin
 *   - `evolution` → status/list/show okuma; accept/reject/defer/rollback/harvest yazma
 *   - `execute_code_js` → sandbox JS çalıştırma → SYSTEM + REVERSIBLE, onay sorar
 */
internal object DeviceToolGatePolicy {
    private val KNOWN = setOf("ui_read", "ui_action", "ui_skill", "check_agent", "evolution", "execute_code_js")

    private val EVOLUTION_READ = setOf("status", "list", "show")

    fun handles(name: String): Boolean = name in KNOWN

    fun isReadOnly(name: String, toolArgs: String): Boolean = when (name) {
        "ui_read", "check_agent" -> true
        "evolution" -> evolutionAction(toolArgs) in EVOLUTION_READ
        else -> false
    }

    private fun evolutionAction(toolArgs: String): String =
        try { JSONObject(toolArgs).optString("action", "status").lowercase() } catch (_: Exception) { "status" }

    fun classify(name: String, toolArgs: String): GateCommand {
        val cap = if (name == "ui_read" || name == "ui_action" || name == "ui_skill") Capability.SCREEN else Capability.SYSTEM
        val read = isReadOnly(name, toolArgs)
        val why = when (name) {
            "ui_read" -> "Read-only accessibility screen dump"
            "ui_action" -> "Taps/types on the device screen via accessibility"
            "ui_skill" -> "Replays a recorded device-operation skill"
            "check_agent" -> "Read-only sub-agent wave status"
            "evolution" -> if (read) "Read-only self-evolution query" else "Self-evolution proposal decision"
            else -> "Sandbox JavaScript execution"
        }
        return GateCommand(name, toolArgs, cap, Reversibility.REVERSIBLE, why)
    }
}
