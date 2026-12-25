package com.openminis.app.ui.canvas

import com.openminis.app.canvas.CanvasAgentEdit
import com.openminis.app.canvas.CanvasAgentQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [T-canvas-deepening] Katmanlar, seçim/dönüşüm, ajan düzenlemeleri,
 * adlandırılmış checkpoint'ler, kalıcılık, WebView bellek/çökme politikası ve
 * dışa aktarma için saf JVM testleri.
 */
class CanvasDeepeningTest {

    private fun tmp(): File = File.createTempFile("canvas-deep-", "").let { f ->
        f.delete()
        f.mkdirs()
        f
    }

    private fun rect(id: String, x0: Float = 0.2f, y0: Float = 0.2f, x1: Float = 0.6f, y1: Float = 0.5f) =
        CanvasAnnotation(
            id = id,
            tool = CanvasTool.RECT,
            color = 0xFFFF0000,
            width = 0.02f,
            points = listOf(CanvasPoint(x0, y0), CanvasPoint(x1, y1)),
        )

    // ── Katmanlar ──

    @Test
    fun `addAnnotation assigns the right layer per tool and old notes migrate`() {
        val c = CanvasController()
        c.addAnnotation(rect("r1"))
        c.addNote(0.5f, 0.5f, "hello")
        assertEquals(CanvasLayer.DRAWING, c.annotations.first { it.id == "r1" }.layer)
        assertEquals(CanvasLayer.NOTES, c.annotations.first { it.tool == CanvasTool.NOTE }.layer)

        // Eski kayıt: layer alanı yok (varsayılan DRAWING) ama NOTE aracı.
        val legacy = """[{"id":"n1","tool":"NOTE","color":65535,"width":0.01,"points":[{"x":0.1,"y":0.2}],"text":"old"}]"""
        val decoded = CanvasAnnotationCodec.decode(legacy)
        assertEquals(1, decoded.size)
        assertEquals(CanvasLayer.NOTES, decoded.first().layer)
    }

    @Test
    fun `hidden layers are skipped by drawing list and agent lines`() {
        val c = CanvasController()
        c.addAnnotation(rect("r1"))
        c.addNote(0.1f, 0.1f, "note")
        c.setLayerVisible(CanvasLayer.NOTES, false)
        assertFalse(c.isLayerVisible(CanvasLayer.NOTES))
        assertEquals(listOf("r1"), c.visibleAnnotations().map { it.id })
        val lines = c.agentLines()
        assertEquals(1, lines.size)
        assertTrue(lines.first().contains("rectangle"))
        c.setLayerVisible(CanvasLayer.NOTES, true)
        assertEquals(2, c.visibleAnnotations().size)
    }

    // ── Seçim ve dönüşüm ──

    @Test
    fun `hit testing picks the topmost visible item and respects layers`() {
        val c = CanvasController()
        c.addAnnotation(rect("r1", 0.1f, 0.1f, 0.4f, 0.4f))
        c.addAnnotation(rect("r2", 0.3f, 0.3f, 0.7f, 0.7f))
        // (0.35,0.35) her ikisinde de var; en üstteki r2 seçilmeli.
        val hit = c.selectAt(0.35f, 0.35f)
        assertEquals("r2", hit?.id)
        assertEquals("r2", c.selectedId)
        // Katmanı gizlenen öğe seçilemez.
        c.setLayerVisible(CanvasLayer.DRAWING, false)
        assertNull(c.selectAt(0.35f, 0.35f))
    }

    @Test
    fun `move scale rotate and delete are undoable`() {
        val c = CanvasController()
        c.addAnnotation(rect("r1"))
        c.select("r1")
        c.beginTransform()
        c.moveSelectedBy(0.1f, 0.1f)
        c.endTransform()
        val moved = c.selected!!
        assertEquals(0.3f, moved.points.first().x, 0.0001f)
        assertEquals(0.3f, moved.points.first().y, 0.0001f)

        c.beginTransform()
        c.scaleSelectedBy(0.5f, 0.5f)
        c.endTransform()
        val scaled = c.selected!!
        assertEquals(0.2f, scaled.points.last().x - scaled.points.first().x, 0.01f)

        c.rotateSelectedBy(45f)
        assertEquals(45f, c.selected!!.rotationDeg, 0.001f)

        assertTrue(c.deleteSelected())
        assertTrue(c.annotations.isEmpty())
        // Geri alma: sil → dönüş → ölçek → taşı sırasıyla geri döner.
        assertTrue(c.undo())
        assertEquals(1, c.annotations.size)
        assertEquals(45f, c.selected!!.rotationDeg, 0.001f)
        assertTrue(c.undo())
        assertEquals(0f, c.selected!!.rotationDeg, 0.001f)
        // Bir adım daha: taşıma öncesi ilk hal.
        assertTrue(c.undo())
        assertEquals(0.2f, c.annotations.first().points.first().x, 0.0001f)
        // Bir adım daha: ekleme öncesi boş tuval.
        assertTrue(c.undo())
        assertTrue(c.annotations.isEmpty())
    }

    @Test
    fun `selection handles resolve rotate and scale positions`() {
        val a = rect("r1", 0.2f, 0.2f, 0.6f, 0.5f)
        val b = CanvasSelection.bbox(a)
        assertEquals(CanvasSelection.Handle.SCALE, CanvasSelection.handleAt(a, b.maxX, b.maxY))
        assertEquals(
            CanvasSelection.Handle.ROTATE,
            CanvasSelection.handleAt(a, b.cx, b.minY - CanvasSelection.ROTATE_HANDLE_OFFSET),
        )
        assertEquals(CanvasSelection.Handle.MOVE, CanvasSelection.handleAt(a, 0.4f, 0.35f))
        assertEquals(CanvasSelection.Handle.NONE, CanvasSelection.handleAt(a, 0.9f, 0.9f))
    }

    @Test
    fun `stroke simplification caps points and keeps endpoints`() {
        val pts = (0 until 2000).map { CanvasPoint(it / 2000f, 0.5f) }
        val simplified = CanvasSelection.simplify(pts, minDistance = 0.0001f, maxPoints = 100)
        assertTrue(simplified.size <= 100)
        assertEquals(pts.first(), simplified.first())
        assertEquals(pts.last(), simplified.last())
        // Aynı noktanın tekrarı sıfır nokta bırakmamalı (minDistance filtresi).
        val dense = List(50) { CanvasPoint(0.5f, 0.5f) } + CanvasPoint(0.6f, 0.6f)
        val out = CanvasSelection.simplify(dense, minDistance = 0.01f)
        assertTrue(out.size <= 3)
    }

    // ── Ajan düzenlemeleri ──

    @Test
    fun `agent note highlight update and delete are undoable`() {
        val c = CanvasController()
        c.addAnnotation(rect("r1"))
        val note = c.applyAgentEdit(
            CanvasAgentEdit(action = "note", x = 0.4f, y = 0.35f, text = "put a button here")
        )
        assertNotNull(note)
        assertEquals(CanvasLayer.AGENT, note!!.layer)
        assertEquals("put a button here", note.text)
        assertEquals(2, c.annotations.size)

        val hl = c.applyAgentEdit(CanvasAgentEdit(action = "highlight", targetId = "r1"))
        assertTrue(hl?.highlighted == true)
        assertTrue(c.annotations.first { it.id == "r1" }.highlighted)

        val upd = c.applyAgentEdit(
            CanvasAgentEdit(action = "update_region", x = 0.2f, y = 0.2f, w = 0.4f, h = 0.3f, text = "primary CTA")
        )
        assertNotNull(upd)

        assertNotNull(c.applyAgentEdit(CanvasAgentEdit(action = "delete", targetId = "r1")))
        assertNull(c.annotations.firstOrNull { it.id == "r1" })

        // Her ajan düzenlemesi tek adım: sırayla geri al.
        assertTrue(c.undo())
        assertNotNull(c.annotations.firstOrNull { it.id == "r1" })
        assertTrue(c.undo())
        assertTrue(c.undo())
        assertTrue(c.undo())
        assertEquals(1, c.annotations.size)
        assertFalse(c.annotations.any { it.layer == CanvasLayer.AGENT })
    }

    @Test
    fun `agent highlight without target draws a region rect on the agent layer`() {
        val c = CanvasController()
        val r = c.applyAgentEdit(
            CanvasAgentEdit(action = "highlight", x = 0.1f, y = 0.1f, w = 0.2f, h = 0.2f, text = "here")
        )
        assertNotNull(r)
        assertEquals(CanvasLayer.AGENT, r!!.layer)
        assertEquals(CanvasTool.RECT, r.tool)
        assertTrue(r.highlighted)
    }

    @Test
    fun `invalid agent edits are rejected without touching history`() {
        val c = CanvasController()
        assertNull(c.applyAgentEdit(CanvasAgentEdit(action = "explode", x = 0.1f, y = 0.1f)))
        assertNull(c.applyAgentEdit(CanvasAgentEdit(action = "note", text = "  ")))
        assertFalse(c.canUndo)
    }

    @Test
    fun `agent edit queue round-trips and acks files`() {
        val root = tmp()
        try {
            val f = CanvasAgentQueue.enqueue(root, CanvasAgentEdit(action = "note", x = 0.3f, y = 0.3f, text = "hi"))
            assertNotNull(f)
            val pending = CanvasAgentQueue.pending(root)
            assertEquals(1, pending.size)
            val read = CanvasAgentQueue.read(pending.first())
            assertEquals("note", read?.action)
            assertEquals("hi", read?.text)
            CanvasAgentQueue.ack(pending.first())
            assertTrue(CanvasAgentQueue.pending(root).isEmpty())
            // Geçersiz girdi kuyruğa girmez.
            assertNull(CanvasAgentQueue.enqueue(root, CanvasAgentEdit(action = "note", text = "")))
        } finally {
            root.deleteRecursively()
        }
    }

    // ── Kalıcılık ve checkpoint ──

    @Test
    fun `state store survives restart with layers and annotations`() {
        val root = tmp()
        try {
            val c1 = CanvasController()
            c1.addAnnotation(rect("r1"))
            c1.addNote(0.5f, 0.5f, "keep me")
            c1.rotateSelectedBy(0f)
            c1.setLayerVisible(CanvasLayer.AGENT, false)
            assertTrue(CanvasStateStore.save(root, c1.exportState()))

            val loaded = CanvasStateStore.load(root)
            assertNotNull(loaded)
            val c2 = CanvasController()
            c2.restoreState(loaded!!, undoable = false)
            assertEquals(2, c2.annotations.size)
            assertFalse(c2.isLayerVisible(CanvasLayer.AGENT))
            assertTrue(c2.annotations.any { it.text == "keep me" && it.layer == CanvasLayer.NOTES })
            assertFalse(c2.canUndo)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `named checkpoints save list restore and delete with html copy`() {
        val root = tmp()
        try {
            val entry = File(root, "designer/index.html").apply {
                parentFile?.mkdirs()
                writeText("<h1>v1</h1>")
            }
            val c = CanvasController()
            c.addAnnotation(rect("r1"))
            c.addNote(0.4f, 0.4f, "first version")
            val cp = CanvasNamedCheckpoints.save(root, "İlk Tasarım", c.exportState(), entry)
            assertNotNull(cp)
            assertEquals("ilk-tasarim", cp!!.name)
            assertEquals(1, CanvasNamedCheckpoints.list(root).size)

            // Sonraki değişiklikler checkpoint'i etkilemez.
            c.addAnnotation(rect("r2"))
            entry.writeText("<h1>v2</h1>")

            val loaded = CanvasNamedCheckpoints.load(root, "ilk-tasarim")
            assertNotNull(loaded)
            assertEquals(2, loaded!!.state.annotations.size)
            assertTrue(CanvasNamedCheckpoints.restoreEntry(loaded, entry))
            assertEquals("<h1>v1</h1>", entry.readText())

            c.restoreState(loaded.state, undoable = true)
            assertEquals(2, c.annotations.size)
            // Checkpoint geri yükleme de geri alınabilir.
            assertTrue(c.undo())
            assertEquals(3, c.annotations.size)

            assertTrue(CanvasNamedCheckpoints.delete(root, "ilk-tasarim"))
            assertTrue(CanvasNamedCheckpoints.list(root).isEmpty())
            assertNull(CanvasNamedCheckpoints.load(root, "ilk-tasarim"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `checkpoint names are sanitized`() {
        assertEquals("ilk-tasarim", CanvasNamedCheckpoints.sanitizeName("İlk Tasarım"))
        assertEquals("suru-1", CanvasNamedCheckpoints.sanitizeName("  sürü 1  "))
        assertNull(CanvasNamedCheckpoints.sanitizeName("!!!"))
        // Yol kaçışı isim üzerinden mümkün değil.
        assertEquals("etcpasswd", CanvasNamedCheckpoints.sanitizeName("../../etc/passwd"))
    }

    // ── WebView bellek ve çökme politikası ──

    @Test
    fun `large html is truncated chunk-wise into a preview file`() {
        val root = tmp()
        try {
            val big = File(root, "designer/index.html").apply {
                parentFile?.mkdirs()
                writeText("<!doctype html><html><body>" + "x".repeat(200_000) + "</body></html>")
            }
            val full = CanvasWebContent.plan(big, root, maxBytes = 10_000_000L)
            assertEquals(WebLoadMode.FULL, full.mode)
            assertEquals(big, full.file)

            val truncated = CanvasWebContent.plan(big, root, maxBytes = 5000L)
            assertEquals(WebLoadMode.TRUNCATED_PREVIEW, truncated.mode)
            assertTrue(truncated.file.isFile)
            assertEquals(File(root, CanvasWebContent.PREVIEW_FILE), truncated.file)
            assertTrue(truncated.loadedBytes <= 5000L)
            assertTrue(truncated.file.readText().contains("truncated for preview"))
            assertTrue(big.readText().length > 200_000)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `renderer guard recovers then gives up after repeated crashes`() {
        val g = CanvasRendererGuard(maxRecoveries = 2, healWindowMs = 60_000L)
        assertTrue(g.onRenderProcessGone(1000L))
        assertEquals(1, g.generation)
        assertEquals(CanvasRendererGuard.State.RECOVERED, g.state)
        g.onPageFinished()
        assertEquals(CanvasRendererGuard.State.HEALTHY, g.state)
        assertTrue(g.onRenderProcessGone(2000L))
        assertEquals(2, g.generation)
        assertFalse(g.onRenderProcessGone(3000L))
        assertEquals(CanvasRendererGuard.State.EXHAUSTED, g.state)
        // Uzun süre sonra pencere sıfırlanır, yeni deneme hakkı doğar.
        assertTrue(g.onRenderProcessGone(3000L + 61_000L))
    }

    // ── Dışa aktarma (HTML) ──

    @Test
    fun `html source export copies entry and writes annotations sidecar`() {
        val root = tmp()
        try {
            val entry = File(root, "designer/index.html").apply {
                parentFile?.mkdirs()
                writeText("<html><body>hello</body></html>")
            }
            val exported = CanvasHtmlExport.export(root, "designer/index.html", "[{\"id\":\"a\"}]", now = 1_700_000_000_000L)
            assertNotNull(exported)
            assertEquals("<html><body>hello</body></html>", exported!!.readText())
            assertTrue(exported.parentFile!!.name == CanvasExportPaths.DIR.substringAfterLast('/'))
            val sidecar = File(exported.parentFile, exported.nameWithoutExtension + ".annotations.json")
            assertTrue(sidecar.isFile)
            assertEquals("[{\"id\":\"a\"}]", sidecar.readText())
            // Kaçış denemesi reddedilir.
            assertNull(CanvasHtmlExport.export(root, "../escape.html", "[]"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `export stamp and paths are deterministic`() {
        val root = tmp()
        try {
            val now = 1_700_000_000_000L
            val png = CanvasExportPaths.png(root, now)
            val pdf = CanvasExportPaths.pdf(root, now)
            assertTrue(png.name.endsWith(".png"))
            assertTrue(pdf.name.endsWith(".pdf"))
            assertTrue(png.parentFile!!.path.endsWith("/.canvas/exports"))
            assertEquals(CanvasExportPaths.png(root, now), png)
            assertTrue(CanvasExportPaths.html(root, "index.html", now).name.startsWith("index-"))
        } finally {
            root.deleteRecursively()
        }
    }

    // ── Ses komutu ──

    @Test
    fun `checkpoint voice command resolves`() {
        assertEquals(CanvasLocalCommand.CHECKPOINT, CanvasLocalCommands.parse("checkpoint"))
        assertEquals(CanvasLocalCommand.SAVE, CanvasLocalCommands.parse("kaydet"))
        assertEquals(CanvasLocalCommand.NONE, CanvasLocalCommands.parse("checkpoint'ten devam et"))
    }

    @Test
    fun `prompt builder carries selection and agent canvas guidance`() {
        val selected = CanvasAnnotation(
            id = "r9", tool = CanvasTool.RECT, color = 0xFFFF0000, width = 0.02f,
            points = listOf(CanvasPoint(0.1f, 0.1f), CanvasPoint(0.5f, 0.4f)),
        )
        val prompt = CanvasPromptBuilder.build(
            transcript = "buraya buton koy",
            annotations = listOf(selected),
            projectRelative = "designer",
            entryRelative = "designer/index.html",
            mode = CanvasMode.DESIGN,
            selected = selected,
        )
        assertTrue(prompt.contains("selected (user picked this item)"))
        assertTrue(prompt.contains("id=r9"))
        assertTrue(prompt.contains("canvas_edit"))
        assertTrue(prompt.contains("layer=drawing"))
    }
}
