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
        // [T-git-panel-tool] Git paneli ajan aracı: okumalar otomatik,
        // stage/unstage/commit/switch_branch/create_branch onay ister.
        "git_panel" to setOf(
            "status", "log", "show", "diff", "branches", "stashes", "remote", "conflicts", "conflict_show",
            "tags", "audit",
        ),
        "app_map" to setOf("overview", "search", "screen"),
        "ui_patch" to setOf("list", "texts"),
        "miniapp" to setOf("list", "icons", "file_list", "file_read", "script_list"),
        "tmux" to setOf("list", "output"),
        // [T-miniapp-platform-gate] The platform tool is registered in
        // AgentTools but had no branch here → every action, including the
        // read-only docs/list/get/test/stats/logs, fell into the
        // UNKNOWN/IRREVERSIBLE fallback: ASK confirmed even `list`, and
        // PLAN/READ_ONLY blocked it. Only the read set is low-risk;
        // create/update/install/install_url/uninstall/clear_data/enable/
        // disable/suspend/configure/export/import_data/export_data/rollback/
        // run_background still confirm (they write workspace files).
        // [T-ekip-00-guvenlik] team aracı: okumalar otomatik, yazmalar (assign,
        // dispatch, stop, handoff_create, role_add) onay ister.
        // [T-oturum-baglam-00] context aracı: 4 okuma otomatik, 4 yazma ASK.
        "context" to setOf("status", "breakdown", "stats", "markers", "defter", "audit"),
        "team" to setOf(
            "status", "members", "tasks", "activity", "playbook", "roles", "triage", "handoffs", "stats",
        ),
        "miniapp_platform" to setOf(
            "docs", "capabilities", "list", "get", "test", "samples", "stats", "logs",
            "permissions", "bus_poll", "versions",
        ),
    )

    /** Tek kaynak: [ExtraToolGatePolicy] bu kümeyi doğrudan kullanır. */
    val NAMES: Set<String> = READ_ACTIONS.keys

    private val DEFAULT_ACTION: Map<String, String> = mapOf(
        "git_task" to "list",
        "git_prep" to "status",
        "git_panel" to "status",
        "app_map" to "overview",
        "ui_patch" to "list",
        "miniapp" to "list",
        "miniapp_platform" to "list",
        "team" to "status",
        "context" to "status",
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
