package com.openminis.app.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tur 2 P1: gate kapsama tutarlılığı.
 *
 * [ExtraToolGatePolicy] artık iş aracı adlarını [WorkToolGatePolicy.NAMES]
 * (tek kaynak) ve cihaz araçlarını [DeviceToolGatePolicy.KNOWN] üzerinden
 * çözer. Bu test, iki listenin ayrışmasını ve bilinmeyen adın yanlışlıkla
 * "düşük riskli" sayılmasını engeller.
 */
class ToolGateCoverageTest {

    @Test
    fun `every work tool is handled and classifies to a known capability`() {
        for (name in WorkToolGatePolicy.NAMES) {
            assertTrue("work tool not handled: $name", ExtraToolGatePolicy.handles(name))
            val cmd = ExtraToolGatePolicy.classify(name, "{}")
            assertNotNull("no GateCommand for $name", cmd)
            assertEquals(Capability.FS, cmd!!.capability)
            assertEquals(Reversibility.REVERSIBLE, cmd.reversibility)
        }
    }

    @Test
    fun `every device tool is handled and read-only set is honoured`() {
        for (name in DeviceToolGatePolicy.KNOWN) {
            assertTrue("device tool not handled: $name", ExtraToolGatePolicy.handles(name))
            assertNotNull(ExtraToolGatePolicy.classify(name, "{}"))
        }
        assertTrue(ExtraToolGatePolicy.isReadOnly("ui_read", "{}"))
        assertTrue(ExtraToolGatePolicy.isReadOnly("check_agent", "{}"))
        assertTrue(ExtraToolGatePolicy.isReadOnly("find_tools", "{}"))
        assertFalse(ExtraToolGatePolicy.isReadOnly("ui_action", "{}"))
        // evolution varsayılan eylemi "status" → salt okunur; yazma eylemleri onay ister.
        assertTrue(ExtraToolGatePolicy.isReadOnly("evolution", "{}"))
        assertTrue(ExtraToolGatePolicy.isReadOnly("evolution", """{"action":"list"}"""))
        assertFalse(ExtraToolGatePolicy.isReadOnly("evolution", """{"action":"accept","id":"p1"}"""))
    }

    @Test
    fun `read-only actions pass, mutating actions ask`() {
        assertTrue(ExtraToolGatePolicy.isReadOnly("tmux", """{"action":"list"}"""))
        assertTrue(ExtraToolGatePolicy.isReadOnly("tmux", "{}"))
        assertFalse(ExtraToolGatePolicy.isReadOnly("tmux", """{"action":"run"}"""))
        assertTrue(ExtraToolGatePolicy.isReadOnly("miniapp", """{"action":"file_list"}"""))
        assertFalse(ExtraToolGatePolicy.isReadOnly("miniapp", """{"action":"create"}"""))
        assertTrue(ExtraToolGatePolicy.isReadOnly("app_map", """{"action":"search"}"""))
        assertFalse(ExtraToolGatePolicy.isReadOnly("ui_patch", """{"action":"set_text"}"""))
    }

    @Test
    fun `unknown names are not handled and never low risk`() {
        assertFalse(ExtraToolGatePolicy.handles("totally_unknown_tool"))
        assertNull(ExtraToolGatePolicy.classify("totally_unknown_tool", "{}"))
        assertFalse(ExtraToolGatePolicy.isReadOnly("totally_unknown_tool", "{}"))
    }

    @Test
    fun `gate fallback keeps unknown and irreversible classification`() {
        val cmd = SecurityGateImpl().classify("totally_unknown_tool", "{}")
        assertEquals(Capability.UNKNOWN, cmd.capability)
        assertEquals(Reversibility.IRREVERSIBLE, cmd.reversibility)
    }
}
