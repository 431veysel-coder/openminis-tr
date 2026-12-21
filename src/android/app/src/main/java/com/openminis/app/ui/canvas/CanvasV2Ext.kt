package com.openminis.app.ui.canvas

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * [T-live-canvas-v2] Değişiklik geçmişi: her "Gönder" bir satır
 * (dosya, zaman, kullanıcı istemi) olarak `.canvas/history.jsonl` dosyasına
 * eklenir. JSON el ile kurulur (org.json bağımlılığı yok) — alan adları sabit.
 */
data class CanvasChange(val file: String, val atMs: Long, val prompt: String)

object CanvasChangeHistory {
    const val DIR = ".canvas"
    const val FILE = "history.jsonl"
    const val MAX = 200

    fun file(workspaceDir: File): File = File(workspaceDir, "$DIR/$FILE")

    fun append(workspaceDir: File, entry: CanvasChange) {
        runCatching {
            val f = file(workspaceDir)
            f.parentFile?.mkdirs()
            val line = "{\"file\":${q(entry.file)},\"atMs\":${entry.atMs},\"prompt\":${q(entry.prompt)}}\n"
            f.appendText(line)
            trim(workspaceDir)
        }
    }

    fun read(workspaceDir: File, limit: Int = 50): List<CanvasChange> {
        val f = file(workspaceDir)
        if (!f.isFile) return emptyList()
        val lines = runCatching { f.readLines() }.getOrDefault(emptyList())
            .filter { it.isNotBlank() }
            .takeLast(limit.coerceAtLeast(1))
        return lines.mapNotNull { parse(it) }.reversed()
    }

    fun clear(workspaceDir: File) {
        runCatching { file(workspaceDir).delete() }
    }

    private fun trim(workspaceDir: File) {
        val f = file(workspaceDir)
        val lines = f.readLines()
        if (lines.size > MAX) f.writeText(lines.takeLast(MAX).joinToString("\n") + "\n")
    }

    private fun q(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "") + "\""

    private fun parse(line: String): CanvasChange? = runCatching {
        val file = field(line, "file")
        val at = Regex("\"atMs\":(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val prompt = field(line, "prompt")
        if (file == null || prompt == null) null else CanvasChange(file, at, prompt)
    }.getOrNull()

    private fun field(line: String, name: String): String? {
        val m = Regex("\"$name\":\"((?:[^\"\\\\]|\\\\.)*)\"").find(line) ?: return null
        return m.groupValues[1].replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\")
    }
}

/** Proje klasörünü ZIP olarak `.canvas/exports/<ad>.zip` altına yazar. */
object CanvasZipExport {
    const val DIR = ".canvas/exports"

    fun export(workspaceDir: File, projectRelative: String): File? {
        val rel = CanvasPathGuard.normalizeRelative(projectRelative) ?: return null
        val root = CanvasPathGuard.resolve(workspaceDir, rel)?.host ?: return null
        if (!root.isDirectory) return null
        val outDir = File(workspaceDir, DIR).apply { mkdirs() }
        val name = rel.replace('/', '-') + "-" + System.currentTimeMillis() + ".zip"
        val out = File(outDir, name)
        return runCatching {
            ZipOutputStream(out.outputStream().buffered()).use { zos ->
                val base = root.toPath()
                root.walkTopDown()
                    .onEnter { it.name !in setOf(".canvas", ".git", "node_modules") }
                    .filter { it.isFile }
                    .forEach { f ->
                        val entryName = base.relativize(f.toPath()).toString().replace('\\', '/')
                        zos.putNextEntry(ZipEntry(entryName))
                        f.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
            }
            out
        }.getOrNull()
    }
}

/**
 * Basit yerel dev-server algılama: `http://127.0.0.1:<port>/` yanıt veriyorsa
 * tuval `file://` yerine o adresi gösterir. Port sırası: proje `.canvas/
 * devserver.json` -> 8080 -> 8000 -> 3000.
 */
object CanvasDevServer {
    const val CONFIG = ".canvas/devserver.json"
    private val DEFAULT_PORTS = listOf(8080, 8000, 3000)

    fun configuredPort(projectDir: File): Int? {
        val f = File(projectDir, CONFIG)
        if (!f.isFile) return null
        val txt = runCatching { f.readText() }.getOrDefault("")
        return Regex("\"port\"\\s*:\\s*(\\d{2,5})").find(txt)?.groupValues?.get(1)?.toIntOrNull()
    }

    fun ports(projectDir: File): List<Int> = (listOfNotNull(configuredPort(projectDir)) + DEFAULT_PORTS).distinct()

    /** Verilen portlardan ilk yanıt vereni döndürür; timeout ms kısa tutulur. */
    fun detect(projectDir: File, timeoutMs: Int = 250): Int? {
        for (p in ports(projectDir)) {
            if (probe(p, timeoutMs)) return p
        }
        return null
    }

    fun probe(port: Int, timeoutMs: Int = 250): Boolean = runCatching {
        val c = URL("http://127.0.0.1:$port/").openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.requestMethod = "HEAD"
        c.instanceFollowRedirects = false
        val code = c.responseCode
        c.disconnect()
        code in 200..499
    }.getOrDefault(false)

    fun url(port: Int): String = "http://127.0.0.1:$port/"
}

/**
 * Tuval tercihleri (oturum workspace'i içinde `.canvas/prefs.json`).
 * Varsayılanlar: sesli giriş açık, TTS kapalı, kalem katmanı varsayılan kapalı,
 * viewport = FIT, gönderince çizimleri temizle = açık.
 */
object CanvasPrefs {
    const val FILE = ".canvas/prefs.json"

    data class Prefs(
        val voiceInput: Boolean = true,
        val tts: Boolean = false,
        val penLayerDefault: Boolean = false,
        val viewport: CanvasViewport = CanvasViewport.FIT,
        val clearDrawingsOnSend: Boolean = true,
    )

    fun file(workspaceDir: File): File = File(workspaceDir, FILE)

    fun load(workspaceDir: File): Prefs {
        val f = file(workspaceDir)
        if (!f.isFile) return Prefs()
        val t = runCatching { f.readText() }.getOrDefault("")
        fun b(key: String, def: Boolean): Boolean =
            Regex("\"$key\"\\s*:\\s*(true|false)").find(t)?.groupValues?.get(1)?.toBoolean() ?: def
        val vp = Regex("\"viewport\"\\s*:\\s*\"(\\w+)\"").find(t)?.groupValues?.get(1)
            ?.let { n -> CanvasViewport.entries.firstOrNull { it.name.equals(n, true) } }
            ?: CanvasViewport.FIT
        return Prefs(
            voiceInput = b("voiceInput", true),
            tts = b("tts", false),
            penLayerDefault = b("penLayerDefault", false),
            viewport = vp,
            clearDrawingsOnSend = b("clearDrawingsOnSend", true),
        )
    }

    fun save(workspaceDir: File, p: Prefs) {
        runCatching {
            val f = file(workspaceDir)
            f.parentFile?.mkdirs()
            f.writeText(
                "{\"voiceInput\":${p.voiceInput},\"tts\":${p.tts},\"penLayerDefault\":${p.penLayerDefault}," +
                    "\"viewport\":\"${p.viewport.name}\",\"clearDrawingsOnSend\":${p.clearDrawingsOnSend}}\n"
            )
        }
    }
}
