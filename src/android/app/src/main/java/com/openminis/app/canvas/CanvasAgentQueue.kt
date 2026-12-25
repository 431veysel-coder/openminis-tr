package com.openminis.app.canvas

import java.io.File

/**
 * [T-canvas-deepening] Ajan → tuval düzenleme kuyruğu.
 *
 * Ajan `canvas_edit` aracını çağırdığında düzenleme, oturum çalışma alanında
 * `.canvas/agent-edits/` altına tek dosya olarak yazılır. Açık tuval bu
 * klasörü kısa aralıkla yoklar, düzenlemeyi [CanvasController.applyAgentEdit]
 * üzerinden uygular (geri alınabilir geçmişe girer) ve dosyayı onaylar.
 *
 * Neden kuyruk: ajan aracı ile UI aynı state dosyasını yazsaydı iki yazar
 * birbirinin değişikliğini ezebilirdi. Kuyrukta her düzenleme ayrı dosya,
 * sahiplik tek: ajan yazar, tuval tüketir.
 */
object CanvasAgentQueue {
    const val DIR = ".canvas/agent-edits"

    fun dir(workspaceDir: File): File = File(workspaceDir, DIR)

    fun enqueue(workspaceDir: File, edit: CanvasAgentEdit): File? {
        val clean = CanvasAgentEdit.sanitize(edit) ?: return null
        val withId = if (clean.id.isBlank()) {
            clean.copy(id = "a${System.currentTimeMillis()}")
        } else clean
        return runCatching {
            val d = dir(workspaceDir)
            d.mkdirs()
            var f = File(d, "${withId.createdAt}-${withId.id}.json")
            var n = 0
            while (f.exists() && n < 50) {
                n++
                f = File(d, "${withId.createdAt}-${withId.id}-$n.json")
            }
            f.writeText(CanvasAgentEdit.encode(withId) + "\n")
            f
        }.getOrNull()
    }

    /** Bekleyen düzenlemeler, eskiden yeniye. */
    fun pending(workspaceDir: File): List<File> {
        val d = dir(workspaceDir)
        if (!d.isDirectory) return emptyList()
        val files = d.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        return files.sortedBy { it.name }
    }

    fun read(file: File): CanvasAgentEdit? = runCatching {
        CanvasAgentEdit.sanitize(CanvasAgentEdit.decode(file.readText()) ?: return null)
    }.getOrNull()

    /** Uygulandıktan (ya da bozuk olduğu anlaşıldıktan) sonra dosyayı kaldır. */
    fun ack(file: File) {
        runCatching { file.delete() }
    }
}
