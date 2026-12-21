package com.openminis.app.ui.canvas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [T-live-canvas] Çekirdek davranış testleri — WebView/Compose yok, saf JVM.
 */
class CanvasCoreTest {

    private fun stroke(id: String = "s1", tool: CanvasTool = CanvasTool.PEN) = CanvasAnnotation(
        id = id,
        tool = tool,
        color = 0xFF00E5FF,
        width = 0.01f,
        points = listOf(CanvasPoint(0.1f, 0.2f), CanvasPoint(0.5f, 0.6f)),
    )

    @Test
    fun `normalizeRelative rejects absolute paths and escapes`() {
        assertNull(CanvasPathGuard.normalizeRelative("/etc/passwd"))
        assertNull(CanvasPathGuard.normalizeRelative("../secret.txt"))
        assertNull(CanvasPathGuard.normalizeRelative("a/../../b.txt"))
        assertNull(CanvasPathGuard.normalizeRelative(""))
        assertNull(CanvasPathGuard.normalizeRelative(".minis/x"))
        assertEquals("designer/index.html", CanvasPathGuard.normalizeRelative("./designer//index.html"))
        assertEquals("sites/demo/index.html", CanvasPathGuard.normalizeRelative("sites/demo/index.html"))
    }

    @Test
    fun `resolve keeps paths inside the workspace root`() {
        val root = File(System.getProperty("java.io.tmpdir"), "canvas-guard-test-${System.nanoTime()}")
        val ok = File(root, "designer").apply { mkdirs() }
        File(ok, "index.html").writeText("<html></html>")
        try {
            val r = CanvasPathGuard.resolve(root, "designer/index.html")
            assertNotNull(r)
            assertEquals("/var/minis/workspace/designer/index.html", r!!.guest)
            assertNull(CanvasPathGuard.resolve(root, "../outside.txt"))
            assertNull(CanvasPathGuard.resolve(root, "/etc/passwd"))
            // symlink escaping the root must be refused (canonical check)
            val link = File(root, "escape").toPath()
            runCatching {
                java.nio.file.Files.createSymbolicLink(link, java.nio.file.Paths.get("/etc"))
            }
            if (java.nio.file.Files.isSymbolicLink(link)) {
                assertNull(CanvasPathGuard.resolve(root, "escape/hosts"))
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `affectsProject matches only the project subtree`() {
        assertTrue(CanvasPathGuard.affectsProject("/var/minis/workspace/designer/style.css", "designer"))
        assertTrue(CanvasPathGuard.affectsProject("/var/minis/workspace/designer", "designer"))
        assertFalse(CanvasPathGuard.affectsProject("/var/minis/workspace/designer2/style.css", "designer"))
        assertFalse(CanvasPathGuard.affectsProject("/var/minis/workspace/notes.md", "designer"))
    }

    @Test
    fun `annotation codec round-trips and emits percentage lines`() {
        val items = listOf(
            stroke("a1"),
            CanvasAnnotation("a2", CanvasTool.RECT, 0xFFFF0000, 0.02f, listOf(CanvasPoint(0.25f, 0.5f), CanvasPoint(0.75f, 0.8f))),
            CanvasAnnotation("a3", CanvasTool.NOTE, 0xFFFFFF00, 0.01f, listOf(CanvasPoint(0.5f, 0.5f)), text = "bigger button"),
        )
        val decoded = CanvasAnnotationCodec.decode(CanvasAnnotationCodec.encode(items))
        assertEquals(items.size, decoded.size)
        assertEquals(CanvasTool.RECT, decoded[1].tool)
        assertEquals("bigger button", decoded[2].text)
        val lines = CanvasAnnotationCodec.toAgentLines(decoded)
        assertTrue(lines[1].contains("rectangle x=25%-75% y=50%-80%"))
        assertTrue(lines[2].contains("note at 50%,50%: bigger button"))
    }

    @Test
    fun `controller undo redo and clear follow stack semantics`() {
        val c = CanvasController()
        assertFalse(c.undo())
        c.addAnnotation(stroke("a1"))
        c.addAnnotation(stroke("a2"))
        assertEquals(2, c.annotations.size)
        assertTrue(c.undo())
        assertEquals(1, c.annotations.size)
        assertEquals("a1", c.annotations.first().id)
        assertTrue(c.canRedo)
        assertTrue(c.redo())
        assertEquals(2, c.annotations.size)
        assertTrue(c.clearAll())
        assertTrue(c.annotations.isEmpty())
        assertTrue(c.undo())
        assertEquals(2, c.annotations.size)
    }

    @Test
    fun `addNote ignores blank text and clamps point`() {
        val c = CanvasController()
        c.addNote(0.2f, 0.2f, "   ")
        assertTrue(c.annotations.isEmpty())
        c.addNote(1.7f, -0.3f, "make it blue")
        assertEquals(1, c.annotations.size)
        assertEquals(1f, c.annotations.first().points.first().x)
        assertEquals(0f, c.annotations.first().points.first().y)
    }

    @Test
    fun `local voice commands resolve short commands only`() {
        assertEquals(CanvasLocalCommand.UNDO, CanvasLocalCommands.parse("Geri al."))
        assertEquals(CanvasLocalCommand.REDO, CanvasLocalCommands.parse("yinele"))
        assertEquals(CanvasLocalCommand.CLEAR, CanvasLocalCommands.parse("temizle"))
        assertEquals(CanvasLocalCommand.REFRESH, CanvasLocalCommands.parse("yenile"))
        assertEquals(CanvasLocalCommand.SAVE, CanvasLocalCommands.parse("kaydet"))
        // sentence-shaped requests go to the agent, not the local handler
        assertEquals(CanvasLocalCommand.NONE, CanvasLocalCommands.parse("butonu geri al"))
        assertEquals(CanvasLocalCommand.NONE, CanvasLocalCommands.parse("bu rengi mavi yap"))
        assertEquals(CanvasLocalCommand.NONE, CanvasLocalCommands.parse(""))
        assertEquals(CanvasLocalCommand.NONE, CanvasLocalCommands.parse("kaydet ve yeni sayfa aç"))
    }

    @Test
    fun `refresh gate coalesces bursts and never exceeds max delay`() {
        val gate = CanvasRefreshGate(windowMs = 350, maxDelayMs = 1500)
        assertTrue(gate.onEvent(0))      // leading edge
        assertFalse(gate.onEvent(50))
        assertFalse(gate.onEvent(200))
        assertTrue(gate.onEvent(400))    // >= 350 since last fire
        // continuous edits: fires at least once per 1.5 s even before the window
        assertFalse(gate.onEvent(500))
        assertTrue(gate.onEvent(1900))   // 1500 ms since last fire (400)
        gate.reset()
        assertTrue(gate.onEvent(5000))   // fresh leading edge after reset
    }

    @Test
    fun `prompt builder carries project, entry and annotation lines`() {
        val prompt = CanvasPromptBuilder.build(
            transcript = "make the header bigger",
            annotations = listOf(stroke("a1")),
            projectRelative = "designer",
            entryRelative = "designer/index.html",
            mode = CanvasMode.DESIGN,
        )
        assertTrue(prompt.startsWith("make the header bigger"))
        assertTrue(prompt.contains("project=/var/minis/workspace/designer"))
        assertTrue(prompt.contains("entry=/var/minis/workspace/designer/index.html"))
        assertTrue(prompt.contains("#1 pen stroke"))
        val noMarks = CanvasPromptBuilder.build("change color", emptyList(), "sites/x", "sites/x/index.html", CanvasMode.WEB)
        assertTrue(noMarks.contains("(no annotations)"))
        assertTrue(noMarks.contains("mode=web"))
    }

    @Test
    fun `designer template is valid html and does not interpolate raw markup`() {
        val html = CanvasPromptBuilder.templateHtml("<script>x</script>")
        assertTrue(html.trimStart().startsWith("<!doctype html>"))
        assertFalse(html.contains("<script>x"))
        assertTrue(html.contains("Live canvas"))
    }
}
