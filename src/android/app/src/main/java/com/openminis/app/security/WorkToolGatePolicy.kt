package com.openminis.app.security

import org.json.JSONObject

/**
 * [T-work-tool-gate] Git paneli / uygulama haritası / arayüz yaması araçları
 * için kapı sınıflandırması.
 *
 * `git_task`, `git_prep`, `app_map`, `ui_patch` `AgentTools`'a kayıtlıdır ama
 * `SecurityGateImpl.classify` içinde dalı yoktu → `else`'e düşüp
 * UNKNOWN/IRREVERSIBLE sayılıyorlardı. Sonuç: ASK modunda `git_task list`
 * gibi salt-okunur çağrılar bile onay soruyor, PLAN/READ_ONLY modlarında
 * gereksiz bloklanıyordu.
 *
 * Kural:
 *  - Salt-okunur eylemler (list/status/gate/overview/search/screen/texts) →
 *    FS + REVERSIBLE, otomatik izinli (isLowRisk).
 *  - Yazma eylemleri (submit/cancel/retry/set/clear/edit/add/remove/reset/
 *    enable/disable/set_text/clear_text) → FS + REVERSIBLE (dosyalar
 *    checkpointable; git commit'i kullanıcı onayıyla zaten korunur).
 */
internal object WorkToolGatePolicy {
    val READ_ACTIONS: Map<String, Set<String>> = mapOf(
        "git_task" to setOf("list", "status"),
        "git_prep" to setOf("status", "gate"),
        "app_map" to setOf("overview", "search", "screen"),
        "ui_patch" to setOf("list", "texts"),
        "miniapp" to setOf("list", "icons", "file_list", "file_read", "script_list"),
        "tmux" to setOf("list", "output"),
    )

    /** Tek kaynak: [ExtraToolGatePolicy] bu kümeyi doğrudan kullanır. */
    val NAMES: Set<String> = READ_ACTIONS.keys

    private val DEFAULT_ACTION: Map<String, String> = mapOf(
        "git_task" to "list",
        "git_prep" to "status",
        "app_map" to "overview",
        "ui_patch" to "list",
        "miniapp" to "list",
        "tmux" to "list",
    )

    fun actionOf(toolArgs: String, toolName: String = "git_task"): String =
        try {
            JSONObject(toolArgs).optString("action", "").lowercase()
                .ifBlank { DEFAULT_ACTION[toolName] ?: "list" }
        } catch (_: Exception) {
            DEFAULT_ACTION[toolName] ?: "list"
        }

    fun isReadOnly(toolName: String, toolArgs: String): Boolean =
        actionOf(toolArgs, toolName) in (READ_ACTIONS[toolName] ?: emptySet())

    fun classify(name: String, toolArgs: String): GateCommand {
        val read = isReadOnly(name, toolArgs)
        return GateCommand(
            name, toolArgs, Capability.FS, Reversibility.REVERSIBLE,
            if (read) "Read-only $name query" else "$name state change (workspace files, checkpointable)",
        )
    }
}
