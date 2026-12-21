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
internal fun registerClaudeCliMimicryField(r: ConfigRegistry, context: Context) {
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

