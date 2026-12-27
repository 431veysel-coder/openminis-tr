package com.openminis.app.security

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [T-live-screen-gate] `live_screen` ve `live_intervention` için kapı
 * sınıflandırması: ikisi de SCREEN + REVERSIBLE olmalı, UNKNOWN/IRREVERSIBLE
 * `else` dalına düşmemeli; `live_intervention` `SecurityGateImpl` tarafından
 * tanınıyor olmalı (aksi halde ASK modunda her çağrı onay sorar).
 */
class LiveScreenGatePolicyTest {

    @Test
    fun liveScreenReadAndControlAreScreenReversible() {
        for (action in listOf("see", "read", "see_read", "status", "start", "stop", "config")) {
            val c = LiveScreenGatePolicy.classify("live_screen", """{"action":"$action"}""")
            assertEquals("live_screen/$action capability", Capability.SCREEN, c.capability)
            assertEquals("live_screen/$action reversibility", Reversibility.REVERSIBLE, c.reversibility)
        }
    }

    @Test
    fun liveInterventionIsKnownToGate() {
        val gate = SecurityGateImpl()
        gate.setPermissionMode(PermissionMode.ASK)
        for (action in listOf("status", "start", "stop", "say", "pause", "resume", "lanes")) {
            val cmd = gate.classify("live_intervention", """{"action":"$action"}""")
            assertEquals("live_intervention/$action capability", Capability.SCREEN, cmd.capability)
            assertEquals("live_intervention/$action reversibility", Reversibility.REVERSIBLE, cmd.reversibility)
        }
    }
}
