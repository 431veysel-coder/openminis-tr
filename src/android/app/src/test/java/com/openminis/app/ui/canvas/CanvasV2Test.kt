package com.openminis.app.ui.canvas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** [T-live-canvas-v2] Viewport, ağ politikası, şablon, dosya ağacı, checkpoint. */
class CanvasV2Test {

    private fun tmpDir(): File =
        File(System.getProperty("java.io.tmpdir"), "canvas-v2-test-${System.nanoTime()}").apply { mkdirs() }

    @Test
    fun `viewport cycles through the presets`() {
        assertEquals(CanvasViewport.PHONE, CanvasViewport.FIT.next())
        assertEquals(CanvasViewport.TABLET, CanvasViewport.PHONE.next())
        assertEquals(CanvasViewport.DESKTOP, CanvasViewport.TABLET.next())
        assertEquals(CanvasViewport.FIT, CanvasViewport.DESKTOP.next())
        assertEquals(0, CanvasViewport.FIT.widthDp)
        assertTrue(CanvasViewport.PHONE.widthDp < CanvasViewport.TABLET.widthDp)
    }

    @Test
    fun `network policy blocks external urls unless allowed`() {
        assertFalse(CanvasNetworkPolicy.shouldBlock("file:///var/minis/workspace/designer/index.html", false))
        assertFalse(CanvasNetworkPolicy.shouldBlock("about:blank", false))
        assertFalse(CanvasNetworkPolicy.shouldBlock("data:text/html,hi", false))
        assertFalse(CanvasNetworkPolicy.shouldBlock("javascript:void(0)", false))
        assertTrue(CanvasNetworkPolicy.shouldBlock("https://cdn.example.com/app.js", false))
        assertTrue(CanvasNetworkPolicy.shouldBlock("http://example.com", false))
        assertFalse(CanvasNetworkPolicy.shouldBlock("https://cdn.example.com/app.js", true))
    }

    @Test
    fun `templates are valid standalone html documents`() {
        for (k in CanvasTemplates.Kind.entries) {
            val html = CanvasTemplates.html(k)
            assertTrue("${k.name} doctype", html.trimStart().startsWith("<!doctype html>"))
            assertTrue("${k.name} closes html", html.contains("</html>"))
            assertTrue("${k.name} has viewport", html.contains("name=\"viewport\""))
            assertTrue("${k.name} has title", html.contains("<title>"))
            assertTrue("${k.name} is not blank", html.length > 200)
        }
        assertEquals(CanvasTemplates.Kind.LANDING, CanvasTemplates.next(CanvasTemplates.Kind.BLANK))
        assertEquals(CanvasTemplates.Kind.BLANK, CanvasTemplates.next(CanvasTemplates.Kind.APP_SCREEN))
    }

    @Test
    fun `file tree lists nested files and hides internal dirs`() {
        val root = tmpDir()
        try {
            File(root, "designer/assets").mkdirs()
            File(root, "designer/index.html").writeText("<html></html>")
            File(root, "designer/assets/logo.svg").writeText("<svg/>")
            File(root, "designer/.canvas").mkdirs()
            File(root, "designer/.canvas/x.json").writeText("{}")
            File(root, "designer/node_modules").mkdirs()
            File(root, "designer/node_modules/a.js").writeText("x")
            val files = CanvasFileTree.list(root)
            assertTrue(files.contains("designer/index.html"))
            assertTrue(files.contains("designer/assets/logo.svg"))
            assertTrue(files.none { it.contains(".canvas") })
            assertTrue(files.none { it.contains("node_modules") })
            // hidden root dirs
            assertTrue(CanvasFileTree.list(File(root, "designer")).none { it.startsWith(".") })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `preview text refuses escapes and binary`() {
        val root = tmpDir()
        try {
            File(root, "index.html").writeText("<h1>hi</h1>")
            File(root, "image.png").writeBytes(byteArrayOf(1, 2, 3))
            assertEquals("<h1>hi</h1>", CanvasFileTree.previewText(root, "index.html"))
            assertNull(CanvasFileTree.previewText(root, "../outside.txt"))
            assertNull(CanvasFileTree.previewText(root, "image.png"))
            assertTrue(CanvasFileTree.isTextual("a/b.css"))
            assertFalse(CanvasFileTree.isTextual("a/b.mp4"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `checkpoint saves restores annotations and entry file`() {
        val root = tmpDir()
        try {
            val entry = File(root, "designer/index.html").apply { parentFile?.mkdirs(); writeText("<h1>v1</h1>") }
            assertFalse(CanvasCheckpoint.hasCheckpoint(root))
            CanvasCheckpoint.save(root, "[{\"id\":\"n1\"}]", entry)
            assertTrue(CanvasCheckpoint.hasCheckpoint(root))
            assertEquals("[{\"id\":\"n1\"}]", CanvasCheckpoint.loadAnnotations(root))
            entry.writeText("<h1>v2</h1>")
            assertTrue(CanvasCheckpoint.restoreEntry(root, entry))
            assertEquals("<h1>v1</h1>", entry.readText())
            assertNotNull(CanvasCheckpoint.loadAnnotations(root))
            // restore without a checkpoint copy → false
            assertFalse(CanvasCheckpoint.restoreEntry(root, File(root, "missing.html")))
        } finally {
            root.deleteRecursively()
        }
    }
}
