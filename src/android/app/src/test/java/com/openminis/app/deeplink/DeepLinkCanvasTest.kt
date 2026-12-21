package com.openminis.app.deeplink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-live-canvas] Parsing contract for `minis://canvas[?session=<id>]`. */
class DeepLinkCanvasTest {

    @Test
    fun `canvas link without session targets the open session`() {
        val a = DeepLinkHandler.parseCanvasLink(null)
        assertTrue(a is DeepLinkAction.OpenCanvas)
        assertNull((a as DeepLinkAction.OpenCanvas).sessionId)
    }

    @Test
    fun `canvas link carries a trimmed session id`() {
        val a = DeepLinkHandler.parseCanvasLink("  ses-42 ")
        assertEquals("ses-42", (a as DeepLinkAction.OpenCanvas).sessionId)
    }

    @Test
    fun `blank session parses as open-session canvas`() {
        assertNull((DeepLinkHandler.parseCanvasLink("   ") as DeepLinkAction.OpenCanvas).sessionId)
    }
}
