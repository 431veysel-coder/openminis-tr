package com.openminis.app.ui.canvas

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * [T-canvas-deepening] Tuvalin tam durumu: anotasyonlar (katmanlarıyla),
 * gizli katmanlar, giriş dosyası, mod ve seçim. HTML içerik ayrı dosyada
 * (giriş dosyası) durur; bu kayıt çizim/not katmanlarını da serileştirir.
 */
@Serializable
data class CanvasState(
    val version: Int = 1,
    val annotations: List<CanvasAnnotation> = emptyList(),
    val hiddenLayers: List<CanvasLayer> = emptyList(),
    val entryRelative: String = "designer/index.html",
    val mode: CanvasMode = CanvasMode.DESIGN,
    val selectedId: String? = null,
    val savedAt: Long = 0L,
)

/**
 * Uygulama kapatılıp açıldığında tuvalin son hali korunsun diye otomatik
 * yazılan durum dosyası: `<workspace>/.canvas/state.json`.
 */
object CanvasStateStore {
    const val FILE = ".canvas/state.json"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun file(workspaceDir: File): File = File(workspaceDir, FILE)

    fun load(workspaceDir: File): CanvasState? {
        val f = file(workspaceDir)
        if (!f.isFile) return null
        return runCatching { json.decodeFromString<CanvasState>(f.readText()) }.getOrNull()
            ?.let { s ->
                // Katman alanı olmayan eski anotasyon kayıtlarını da normalize et.
                s.copy(annotations = CanvasAnnotationCodec.decode(CanvasAnnotationCodec.encode(s.annotations)))
            }
    }

    fun save(workspaceDir: File, state: CanvasState): Boolean = runCatching {
        val f = file(workspaceDir)
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(json.encodeToString(state.copy(savedAt = System.currentTimeMillis())) + "\n")
        if (!tmp.renameTo(f)) {
            f.writeText(tmp.readText())
            tmp.delete()
        }
        true
    }.getOrDefault(false)
}

/**
 * Adlandırılmış checkpoint'ler: kullanıcı "kaydet" dediğinde durum (anotasyon
 * + katmanlar + giriş HTML kopyası) isimle saklanır; "şu checkpoint'ten devam
 * et" dendiğinde hem çizim katmanı hem HTML birlikte geri yüklenir.
 * Depo: `<workspace>/.canvas/checkpoints/<isim>.json`.
 */
object CanvasNamedCheckpoints {
    const val DIR = ".canvas/checkpoints"
    private const val MAX_HTML_BYTES = 2 * 1024 * 1024L
    private const val MAX_NAME_LEN = 40

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    data class Checkpoint(
        val name: String,
        val savedAt: Long = 0L,
        val state: CanvasState = CanvasState(),
        val entryHtml: String? = null,
    )

    fun dir(workspaceDir: File): File = File(workspaceDir, DIR)

    /**
     * İsmi dosya adına güvenle çevirir: Türkçe karakterler ASCII'ye katlanır,
     * boşluklar `-` olur, izin verilmeyen karakterler atılır. Boş kalırsa null.
     */
    fun sanitizeName(raw: String): String? {
        val folded = foldTurkish(raw.trim())
            .lowercase()
            .replace(Regex("[\\s_]+"), "-")
            .replace(Regex("[^a-z0-9-]"), "")
            .replace(Regex("-+"), "-")
            .trim('-')
            .take(MAX_NAME_LEN)
        return folded.ifEmpty { null }
    }

    private fun foldTurkish(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                'ç', 'Ç' -> append('c')
                'ğ', 'Ğ' -> append('g')
                'ı', 'İ', 'i' -> append('i')
                'ö', 'Ö' -> append('o')
                'ş', 'Ş' -> append('s')
                'ü', 'Ü' -> append('u')
                else -> append(ch)
            }
        }
    }

    fun fileFor(workspaceDir: File, name: String): File? {
        val safe = sanitizeName(name) ?: return null
        return File(dir(workspaceDir), "$safe.json")
    }

    fun save(workspaceDir: File, name: String, state: CanvasState, entryFile: File? = null): Checkpoint? {
        val safe = sanitizeName(name) ?: return null
        val html = entryFile?.takeIf { f ->
            f.isFile && f.length() in 0..MAX_HTML_BYTES &&
                CanvasProjectFiles.isTextual(f.name) && CanvasProjectFiles.isTextualContent(f)
        }?.let { f -> runCatching { f.readText() }.getOrNull() }
        val cp = Checkpoint(
            name = safe,
            savedAt = System.currentTimeMillis(),
            state = state.copy(savedAt = System.currentTimeMillis()),
            entryHtml = html,
        )
        return runCatching {
            val f = File(dir(workspaceDir), "$safe.json")
            f.parentFile?.mkdirs()
            f.writeText(json.encodeToString(cp) + "\n")
            cp
        }.getOrNull()
    }

    fun load(workspaceDir: File, name: String): Checkpoint? {
        val f = fileFor(workspaceDir, name) ?: return null
        if (!f.isFile) return null
        return runCatching { json.decodeFromString<Checkpoint>(f.readText()) }.getOrNull()
    }

    fun list(workspaceDir: File): List<Checkpoint> {
        val d = dir(workspaceDir)
        if (!d.isDirectory) return emptyList()
        val files = d.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { f ->
            runCatching { json.decodeFromString<Checkpoint>(f.readText()) }.getOrNull()
        }.sortedByDescending { it.savedAt }
    }

    fun delete(workspaceDir: File, name: String): Boolean {
        val f = fileFor(workspaceDir, name) ?: return false
        return runCatching { f.isFile && f.delete() }.getOrDefault(false)
    }

    /** HTML kopyasını giriş dosyasına geri yazar; kopya yoksa false. */
    fun restoreEntry(checkpoint: Checkpoint, entryFile: File): Boolean {
        val html = checkpoint.entryHtml ?: return false
        return runCatching {
            entryFile.parentFile?.mkdirs()
            entryFile.writeText(html)
            true
        }.getOrDefault(false)
    }
}
