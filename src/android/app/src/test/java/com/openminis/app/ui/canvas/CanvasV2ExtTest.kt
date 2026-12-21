package com.openminis.app.ui.canvas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/** [T-live-canvas-v2] geçmiş, ZIP, dev-server, tercihler. */
class CanvasV2ExtTest {

    private fun tmp(): File =
        File(System.getProperty("java.io.tmpdir"), "canvas-v2ext-${System.nanoTime()}").apply { mkdirs() }

    @Test
    fun `change history round-trips and caps entries`() {
        val root = tmp()
        try {
            assertTrue(CanvasChangeHistory.read(root).isEmpty())
            CanvasChangeHistory.append(root, CanvasChange("designer/index.html", 1000L, "make the header red"))
            CanvasChangeHistory.append(root, CanvasChange("designer/index.html", 2000L, "quote \" and \\ slash"))
            val rows = CanvasChangeHistory.read(root)
            assertEquals(2, rows.size)
            assertEquals("quote \" and \\ slash", rows.first().prompt) // newest first
            assertEquals(1000L, rows.last().atMs)
            assertEquals("designer/index.html", rows.last().file)
            CanvasChangeHistory.clear(root)
            assertTrue(CanvasChangeHistory.read(root).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `zip export bundles project files and refuses escapes`() {
        val root = tmp()
        try {
            val proj = File(root, "designer").apply { mkdirs() }
            File(proj, "index.html").writeText("<h1>one</h1>")
            File(proj, "assets").mkdirs()
            File(proj, "assets/app.css").writeText("body{}")
            File(proj, ".canvas").mkdirs()
            File(proj, ".canvas/x.json").writeText("{}")
            val zip = CanvasZipExport.export(root, "designer")
            assertNotNull(zip)
            ZipFile(zip!!).use { zf ->
                val names = zf.entries().toList().map { it.name }.sorted()
                assertEquals(listOf("assets/app.css", "index.html"), names)
            }
            assertNull(CanvasZipExport.export(root, "../escape"))
            assertNull(CanvasZipExport.export(root, "nope"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `devserver config port is read and probed ports include defaults`() {
        val root = tmp()
        try {
            assertNull(CanvasDevServer.configuredPort(root))
            assertEquals(listOf(8080, 8000, 3000), CanvasDevServer.ports(root))
            File(root, ".canvas").mkdirs()
            File(root, ".canvas/devserver.json").writeText("{\"port\": 5173}")
            assertEquals(5173, CanvasDevServer.configuredPort(root))
            assertEquals(listOf(5173, 8080, 8000, 3000), CanvasDevServer.ports(root))
            assertEquals("http://127.0.0.1:5173/", CanvasDevServer.url(5173))
            // nothing listens on this high port in the test sandbox
            assertFalse(CanvasDevServer.probe(59999, timeoutMs = 80))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `prefs default and round-trip`() {
        val root = tmp()
        try {
            val d = CanvasPrefs.load(root)
            assertEquals(CanvasPrefs.Prefs(), d)
            assertTrue(d.voiceInput)
            assertFalse(d.tts)
            assertEquals(CanvasViewport.FIT, d.viewport)
            val custom = CanvasPrefs.Prefs(
                voiceInput = false, tts = true, penLayerDefault = true,
                viewport = CanvasViewport.PHONE, clearDrawingsOnSend = false,
            )
            CanvasPrefs.save(root, custom)
            assertEquals(custom, CanvasPrefs.load(root))
        } finally {
            root.deleteRecursively()
        }
    }
}
