package com.openminis.app.ui.canvas

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * [T-live-canvas-v2] Değişiklik geçmişi: her "Gönder" bir satır
 * (dosya, zaman, kullanıcı istemi) olarak `.canvas/history.jsonl` dosyasına
 * eklenir. kotlinx.serialization ile JSON Lines formatında.
 * Yazma atomik: temp dosyaya yaz → rename. Okumada query filtresi desteklenir.
 */
@Serializable
data class CanvasChange(val file: String, val atMs: Long, val prompt: String)

object CanvasChangeHistory {
    const val DIR = ".canvas"
    const val FILE = "history.jsonl"
    const val MAX = 200

    private val json = Json { ignoreUnknownKeys = true }

    fun file(workspaceDir: File): File = File(workspaceDir, "$DIR/$FILE")

    fun append(workspaceDir: File, entry: CanvasChange) {
        runCatching {
            val f = file(workspaceDir)
            f.parentFile?.mkdirs()
            val line = json.encodeToString(entry) + "\n"
            // Atomic write: read all, append, trim, write to temp, rename
            val allLines = if (f.isFile) f.readLines() else emptyList<String>()
            val updated = (allLines + line).filter { it.isNotBlank() }.takeLast(MAX)
            val temp = File(f.parentFile, "${f.name}.tmp")
            temp.writeText(updated.joinToString("\n") + "\n")
            temp.renameTo(f)
        }
    }

    fun read(workspaceDir: File, limit: Int = 50, query: String? = null): List<CanvasChange> {
        val f = file(workspaceDir)
        if (!f.isFile) return emptyList()
        val lines = runCatching { f.readLines() }.getOrDefault(emptyList())
            .filter { it.isNotBlank() }
            .filter { query == null || it.contains(query, ignoreCase = true) }
            .takeLast(limit.coerceAtLeast(1))
        return lines.mapNotNull { json.decodeFromString<CanvasChange>(it) }.reversed()
    }

    fun clear(workspaceDir: File) {
        runCatching { file(workspaceDir).delete() }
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
 * viewport = FIT, gönderince çizimleri temizle = açık, harici ağ kapalı,
 * eller serbest max yeniden başlatma = 20.
 */
object CanvasPrefs {
    const val FILE = ".canvas/prefs.json"

    @Serializable
    data class Prefs(
        val voiceInput: Boolean = true,
        val tts: Boolean = false,
        val penLayerDefault: Boolean = false,
        val viewport: CanvasViewport = CanvasViewport.FIT,
        val clearDrawingsOnSend: Boolean = true,
        val allowExternal: Boolean = false,
        val maxHandsFreeRestarts: Int = 20,
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun file(workspaceDir: File): File = File(workspaceDir, FILE)

    fun load(workspaceDir: File): Prefs {
        val f = file(workspaceDir)
        if (!f.isFile) return Prefs()
        return try { json.decodeFromString<Prefs>(f.readText()) } catch (_: Exception) { Prefs() }
    }

    fun save(workspaceDir: File, p: Prefs) {
        runCatching {
            val f = file(workspaceDir)
            f.parentFile?.mkdirs()
            f.writeText(json.encodeToString(p) + "\n")
        }
    }
}
