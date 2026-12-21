package com.openminis.app.config

import android.content.Context

/**
 * [T-claude-cli-mimicry-opt-in] Explicit opt-in for the Claude CLI client
 * fingerprint (kept out of ConfigBuiltins.kt to respect the architecture
 * policy line ceiling — the same registration is forwarded from
 * ConfigBuiltins.registerSecurity).
 */
/**
 * [T-claude-cli-mimicry-opt-in] Explicit opt-in for the Claude CLI client
 * fingerprint. OFF by default: sending the official CLI's User-Agent and
 * X-Stainless-* headers is client impersonation and carries a provider
 * Terms-of-Service risk. Bound to the same prefs+key as
 * [com.openminis.app.auth.ClaudeCliMimicryGate] so the CLI, the Settings
 * switch and the request paths read one value.
 */
internal fun registerSecurityExtras(r: ConfigRegistry, context: Context) {
    registerClaudeCliMimicryField(r, context)
    registerPrivilegeAutomation(r, context)
}

private fun registerClaudeCliMimicryField(r: ConfigRegistry, context: Context) {
    val prefs = context.getSharedPreferences("minis_settings", Context.MODE_PRIVATE)
    r.register(
        com.openminis.app.config.fields.PrefsBoolField(
            path = "security.claudeCliMimicry",
            displayName = "Claude CLI fingerprint (opt-in)",
            description = "DANGER / TOS RISK: when ON, Anthropic OAuth, chat and usage requests send " +
                "the official Claude CLI client headers (claude-cli User-Agent, X-Stainless-*, X-App: cli) " +
                "so the backend treats this app as the official CLI. Client impersonation can violate the " +
                "provider's terms of service and can break at any time. Default OFF; leave OFF unless you " +
                "accept that risk.",
            prefs = prefs,
            key = com.openminis.app.auth.ClaudeCliMimicryGate.KEY,
            defaultValue = false,
            risk = com.openminis.app.config.ConfigRisk.SENSITIVE,
        )
    )
}


/**
 * [T-privilege-automation] Reboot-time permission re-grant switch. When ON the
 * PrivilegeBootReceiver re-applies the runtime permissions (pm grant via
 * Shizuku) after BOOT_COMPLETED — see admin/PrivilegeBootReceiver.kt. Default ON
 * (harmless: it only re-grants permissions the manifest declares).
 */
private fun registerPrivilegeAutomation(r: ConfigRegistry, context: Context) {
    val prefs = context.getSharedPreferences("minis_settings", Context.MODE_PRIVATE)
    r.register(
        com.openminis.app.config.fields.PrefsBoolField(
            path = "security.privilegeAutomation",
            displayName = "Re-apply privileges after reboot",
            description = "When ON, the app re-grants its runtime permissions (via Shizuku) after the " +
                "device reboots and re-applies the saved minis-privilege grants. Data is never touched. " +
                "Default ON.",
            prefs = prefs,
            key = com.openminis.app.admin.PrivilegeBootReceiver.KEY_AUTOMATION,
            defaultValue = true,
            risk = com.openminis.app.config.ConfigRisk.SENSITIVE,
        )
    )
}
