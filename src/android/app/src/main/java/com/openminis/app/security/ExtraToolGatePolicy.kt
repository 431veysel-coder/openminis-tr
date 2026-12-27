package com.openminis.app.security

/**
 * [T-tool-gate-extra] Single dispatch point for the tools whose `classify`
 * branches live outside `SecurityGateImpl`:
 *
 *  - work tools  ([WorkToolGatePolicy]): git_task, git_prep, app_map, ui_patch, miniapp, tmux
 *  - device tools ([DeviceToolGatePolicy]): ui_read, ui_action, ui_skill,
 *    check_agent, evolution, execute_code_js
 *
 * `SecurityGateImpl` is on the architecture line ceiling, so its `when` ends
 * with a one-line call into [classify]; unknown names keep the old
 * UNKNOWN/IRREVERSIBLE fallback in the caller.
 */
internal object ExtraToolGatePolicy {
    private val WORK = setOf("git_task", "git_prep", "app_map", "ui_patch", "miniapp", "tmux")

    fun handles(name: String): Boolean = name in WORK || DeviceToolGatePolicy.handles(name)

    /** Returns null for names this object does not own (the caller keeps its own UNKNOWN fallback). */
    fun classify(name: String, toolArgs: String): GateCommand? = when {
        name in WORK -> WorkToolGatePolicy.classify(name, toolArgs)
        DeviceToolGatePolicy.handles(name) -> DeviceToolGatePolicy.classify(name, toolArgs)
        else -> null
    }

    /** Read-only fast path for [SecurityGateImpl.isLowRisk]; unknown names are never low risk. */
    fun isReadOnly(name: String, toolArgs: String): Boolean = when {
        name in WORK -> WorkToolGatePolicy.isReadOnly(name, toolArgs)
        DeviceToolGatePolicy.handles(name) -> DeviceToolGatePolicy.isReadOnly(name, toolArgs)
        else -> false
    }
}
