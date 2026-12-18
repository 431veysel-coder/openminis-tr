package com.openminis.app.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-live-screen] Dijital asistan gözü aracının şema ve hata sözleşmesi. */
class LiveScreenToolTest {

    @Test
    fun schemaAdvertisesSeeAndRead() {
        val def = LiveScreenTool.definition()
        assertEquals("live_screen", def.name)
        assertTrue(def.description.contains("action=see"))
        assertTrue(def.description.contains("action=read"))
        assertTrue(def.parameters.containsKey("action"))
        assertEquals(listOf("tool_title"), def.required)
    }

    @Test
    fun unknownActionFailsWithHint() {
        val r = LiveScreenTool.execute("""{"tool_title":"x","action":"zoom"}""", null, null)
        assertFalse(r.success)
        assertEquals(ToolErrorCode.INVALID_ARGUMENTS, r.errorCode)
        assertTrue(r.output.contains("see / read"))
    }

    @Test
    fun badJsonFailsCleanly() {
        val r = LiveScreenTool.execute("not-json", null, null)
        assertFalse(r.success)
    }
}
