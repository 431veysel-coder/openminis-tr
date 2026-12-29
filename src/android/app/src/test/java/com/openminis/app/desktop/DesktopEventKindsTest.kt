package com.openminis.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Test

/** [T-desktop-events-kind] Olay türü biçimi, türü çıkarma ve tür süzgeci. */
class DesktopEventKindsTest {

    @Test
    fun format_roundtrip_kind() {
        val line = DesktopEventKinds.format("09:15", DesktopEventKinds.MINIAPP, "kuruldu: hesap")
        assertEquals("09:15 · [miniapp] kuruldu: hesap", line)
        assertEquals(DesktopEventKinds.MINIAPP, DesktopEventKinds.kindOf(line))
        assertEquals(DesktopEventKinds.ERROR, DesktopEventKinds.kindOf("10:00 · [error] patladı"))
        assertEquals(DesktopEventKinds.OTHER, DesktopEventKinds.kindOf("10:00 · türsüz eski satır"))
    }

    @Test
    fun unknown_kind_falls_back_and_text_is_capped() {
        val line = DesktopEventKinds.format("11:00", "bilinmeyen", "x".repeat(300))
        assertEquals(DesktopEventKinds.OTHER, DesktopEventKinds.kindOf(line))
        assertEquals(160, line.substringAfter("] ").length)
    }

    @Test
    fun filter_by_kind() {
        val lines = listOf(
            "09:00 · [miniapp] a",
            "09:01 · [error] b",
            "09:02 · türsüz",
            "09:03 · [build] c",
        )
        assertEquals(1, DesktopEventKinds.filter(lines, DesktopEventKinds.MINIAPP).size)
        assertEquals(1, DesktopEventKinds.filter(lines, DesktopEventKinds.OTHER).size)
        assertEquals(4, DesktopEventKinds.filter(lines, null).size)
        assertEquals(4, DesktopEventKinds.filter(lines, "").size)
    }
}
