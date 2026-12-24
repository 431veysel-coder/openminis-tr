package com.openminis.app.security

import org.json.JSONObject

/**
 * [T-live-screen-gate] `live_screen` sınıflandırması — SecurityGateImpl'in
 * `else` dalına düşüp "bilinmeyen / geri alınamaz" (UNKNOWN, IRREVERSIBLE)
 * sayılmasını engeller.
 *
 * `see` / `read` / `see_read` / `status` / `config(oku)` yalnız ekranı
 * gözlemler (fiziksel ekrana dokunmaz): Capability.SCREEN + REVERSIBLE.
 * `start` / `stop` oturumun TTL penceresini açar/kapatır: yine SCREEN,
 * REVERSIBLE — kalıcı bir değişiklik yok, TTL kendiliğinden kapatır.
 */
internal object LiveScreenGatePolicy {
    val READ_ACTIONS = setOf("see", "read", "see_read", "status")

    fun isReadOnly(toolArgs: String): Boolean = actionOf(toolArgs) in READ_ACTIONS

    fun classify(name: String, toolArgs: String): GateCommand =
        if (isReadOnly(toolArgs)) {
            GateCommand(
                name, toolArgs, Capability.SCREEN, Reversibility.REVERSIBLE,
                "Read-only live screen capture/text (does not touch the physical screen)",
            )
        } else {
            GateCommand(
                name, toolArgs, Capability.SCREEN, Reversibility.REVERSIBLE,
                "Opens/closes the time-boxed live screen session or changes its config",
            )
        }

    private fun actionOf(toolArgs: String): String =
        try { JSONObject(toolArgs).optString("action", "").lowercase() } catch (_: Exception) { "" }
}
