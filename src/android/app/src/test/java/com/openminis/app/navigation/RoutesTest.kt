package com.openminis.app.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-tmux-lanes-screen] Yeni lane rotası + mevcut yardımcıların biçim
 * sözleşmesi: sessionId verilmezse çıplak rota, verilirse sorgu parametresi.
 */
class RoutesTest {

    @Test
    fun `terminal lanes route omits the query when no session is given`() {
        assertEquals(Routes.TERMINAL_LANES, Routes.terminalLanes())
        assertEquals(Routes.TERMINAL_LANES, Routes.terminalLanes("   "))
        assertTrue(Routes.TERMINAL_LANES_SESSION.startsWith(Routes.TERMINAL_LANES + "?"))
    }

    @Test
    fun `terminal lanes route encodes the session id`() {
        val r = Routes.terminalLanes("a b/c")
        assertTrue(r.startsWith(Routes.TERMINAL_LANES + "?sessionId="))
        assertTrue("boşluk kodlanmalı: $r", !r.contains(" "))
        assertTrue(!r.substringAfter("sessionId=").contains("/"))
    }

    @Test
    fun `miniapp viewer route is built with the app id`() {
        assertTrue(Routes.miniAppViewer("app1").startsWith("mini_app_viewer/"))
        assertTrue(Routes.miniAppViewer("app1").endsWith("app1"))
    }
}
