package com.openminis.app.security

import org.json.JSONObject

/**
 * [T-live-screen-gate] `live_screen` ve `live_intervention` sınıflandırması —
 * SecurityGateImpl'in `else` dalına düşüp "bilinmeyen / geri alınamaz"
 * (UNKNOWN, IRREVERSIBLE) sayılmasını engeller.
 *
 * `see` / `read` / `see_read` / `status` / `config(oku)` yalnız ekranı
 * gözlemler (fiziksel ekrana dokunmaz): Capability.SCREEN + REVERSIBLE.
 * `start` / `stop` oturumun TTL penceresini açar/kapatır: yine SCREEN,
 * REVERSIBLE — kalıcı bir değişiklik yok, TTL kendiliğinden kapatır.
 *
 * [T-live-intervention-policy] `live_intervention` aracı aynı ekran kanalını
 * kullanır (ekran karesi + mikrofon → model). status/stop/pause/resume/say/lanes
 * geri alınabilir; `start` yeni bir oturum açar (SCREEN, REVERSIBLE, TTL'li) —
 * hiçbiri `else` dalına düşüp UNKNOWN/IRREVERSIBLE sayılmaz.
 */
internal object LiveScreenGatePolicy {
    val READ_ACTIONS = setOf("see", "read", "see_read", "status")

    /** live_intervention: geri alınabilir yönetim eylemleri. */
    val INTERVENTION_REVERSIBLE = setOf(
        "status", "stop", "pause", "resume", "say", "lanes", "start",
    )

    fun isReadOnly(toolArgs: String): Boolean = actionOf(toolArgs) in READ_ACTIONS

    fun classify(name: String, toolArgs: String): GateCommand {
        val action = actionOf(toolArgs)
        return if (name == "live_intervention") {
            if (action in INTERVENTION_REVERSIBLE) {
                GateCommand(
                    name, toolArgs, Capability.SCREEN, Reversibility.REVERSIBLE,
                    "Live intervention session control (screen+mic stream to the model, TTL-bounded, reversible)",
                )
            } else {
                GateCommand(
                    name, toolArgs, Capability.SCREEN, Reversibility.REVERSIBLE,
                    "Live intervention session (time-boxed, reversible)",
                )
            }
        } else if (isReadOnly(toolArgs)) {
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
    }

    private fun actionOf(toolArgs: String): String =
        try { JSONObject(toolArgs).optString("action", "").lowercase() } catch (_: Exception) { "" }
}
