package com.openminis.app.auth

import android.content.Context
import android.content.SharedPreferences

/**
 * [T-claude-cli-mimicry-opt-in] Master switch for the Claude CLI client
 * fingerprint ([ClaudeCliMimicryHeaders]).
 *
 * The upstream project sends the official `claude-cli` User-Agent plus the
 * `X-Stainless-*` / `X-App: cli` headers on Anthropic OAuth, chat and usage
 * requests so the backend treats this app as the official CLI. Impersonating
 * another vendor's client is a Terms-of-Service risk and the provider can
 * change or revoke the fingerprint at any moment, so the behaviour is OFF by
 * default. Users who want it can opt in explicitly:
 *
 *  - Settings → Providers → "Claude CLI fingerprint" (with a warning), or
 *  - `minis-config set security.claudeCliMimicry true`
 *
 * When OFF no header is added and the npm dist-tag version lookup is never
 * consulted — requests look like plain app traffic.
 */
object ClaudeCliMimicryGate {

    /** Same store as the rest of the app-wide settings (see ConfigBuiltins). */
    const val PREFS_NAME = "minis_settings"
    const val KEY = "claude_cli_mimicry_enabled"

    @Volatile
    private var prefs: SharedPreferences? = null

    /** Called once from Application.onCreate — safe to call again. */
    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /** Default OFF. A process without init() stays OFF as well. */
    val enabled: Boolean
        get() = prefs?.getBoolean(KEY, false) ?: false

    /** Test hook: inject a prefs store without an Android Context. */
    fun setPrefsForTest(p: SharedPreferences?) {
        prefs = p
    }
}
