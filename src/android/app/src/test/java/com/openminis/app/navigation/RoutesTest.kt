package com.openminis.app.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-tmux-lanes-screen] Yeni lane rotası + mevcut yardımcıların biçim
 * sözleşmesi: sessionId verilmezse çıplak rota, verilirse sorgu parametresi.
 *
 * Not: `android.net.Uri.encode` düz JVM birim testinde stub'dır (null döner);
 * bu yüzden sorgu biçimi yalnız şablon sabitleri üzerinden doğrulanır.
 */
class RoutesTest {

    @Test
    fun `terminal lanes route omits the query when no session is given`() {
        assertEquals(Routes.TERMINAL_LANES, Routes.terminalLanes())
        assertEquals(Routes.TERMINAL_LANES, Routes.terminalLanes("   "))
        assertEquals("terminal_lanes?sessionId={sessionId}", Routes.TERMINAL_LANES_SESSION)
    }

    @Test
    fun `terminal lanes route carries the session id as a query parameter`() {
        val r = Routes.terminalLanes("sess-1")
        assertTrue("sorgu parametresi eklenmeli: $r", r.startsWith(Routes.TERMINAL_LANES + "?sessionId="))
    }

    @Test
    fun `miniapp viewer route template is declared`() {
        assertEquals("mini_app_viewer/{appId}", Routes.MINI_APP_WEB)
        assertTrue(Routes.miniAppViewer("app1").startsWith("mini_app_viewer/"))
    }
}
