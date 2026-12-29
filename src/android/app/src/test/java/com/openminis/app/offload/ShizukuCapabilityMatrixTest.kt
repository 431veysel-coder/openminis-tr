package com.openminis.app.offload

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-shizuku-capability-matrix] Yol seçimi, komut denetimi, gruplama, uyarı. */
class ShizukuCapabilityMatrixTest {

    private val read = ShizukuCapabilityMatrix.byId("settings_get")!!
    private val destructive = ShizukuCapabilityMatrix.byId("settings_put")!!
    private val reboot = ShizukuCapabilityMatrix.byId("reboot")!!

    @Test
    fun route_for_covers_three_scenarios() {
        assertEquals(ShizukuRoute.SHIZUKU, ShizukuCapabilityMatrix.routeFor(read, ShizukuState.READY, suAvailable = false))
        assertEquals(ShizukuRoute.NONE, ShizukuCapabilityMatrix.routeFor(read, ShizukuState.INSTALLED_NOT_RUNNING, suAvailable = false))
        assertEquals(ShizukuRoute.SU, ShizukuCapabilityMatrix.routeFor(reboot, ShizukuState.READY, suAvailable = true))
        assertEquals(ShizukuRoute.NONE, ShizukuCapabilityMatrix.routeFor(reboot, ShizukuState.READY, suAvailable = false))
    }

    @Test
    fun validate_command_rejects_shell_operators() {
        listOf("ls; rm -rf /", "a && b", "a || b", "a | b", "echo $(id)", "ls > out", "cat `id`").forEach {
            assertNotNull("reddedilmeli: $it", ShizukuCapabilityMatrix.validateCommand(it))
        }
        assertNull(ShizukuCapabilityMatrix.validateCommand("pm list packages"))
        assertNotNull(ShizukuCapabilityMatrix.validateCommand("   "))
        assertNotNull(ShizukuCapabilityMatrix.validateCommand("x".repeat(4001)))
    }

    @Test
    fun grouped_covers_every_capability() {
        val grouped = ShizukuCapabilityMatrix.grouped(ShizukuState.READY, suAvailable = false)
        val total = grouped.values.sumOf { it.size }
        assertEquals(ShizukuCapabilityMatrix.CAPABILITIES.size, total)
        assertEquals(15, ShizukuCapabilityMatrix.CAPABILITIES.size)
        assertTrue(grouped[ShizukuRoute.SHIZUKU].orEmpty().isNotEmpty())
        assertTrue(grouped[ShizukuRoute.NONE].orEmpty().any { it.id == "reboot" })
    }

    @Test
    fun state_line_mentions_root_when_available() {
        assertTrue(ShizukuCapabilityMatrix.stateLine(ShizukuState.READY, suAvailable = true).first.contains("kök var"))
        assertTrue(ShizukuCapabilityMatrix.stateLine(ShizukuState.NOT_INSTALLED, suAvailable = false).first.contains("kurulu değil"))
        assertTrue(ShizukuCapabilityMatrix.stateLine(ShizukuState.INSTALLED_NOT_RUNNING, suAvailable = false).first.contains("çalışmıyor"))
        assertEquals("Yok", ShizukuRoute.NONE.label)
    }

    @Test
    fun needs_confirm_for_danger_and_always_ask() {
        assertTrue(ShizukuCapabilityMatrix.needsConfirm(destructive))
        assertTrue(ShizukuCapabilityMatrix.needsConfirm(read, alwaysAsk = true))
        assertTrue(!ShizukuCapabilityMatrix.needsConfirm(read))
    }
}
