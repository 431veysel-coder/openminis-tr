package com.openminis.app.miniapp

import android.content.Context
import java.io.File

/**
 * [T-miniapp-storage] Mini uygulama kalıcı dosya deposu.
 *
 * Bir mini uygulamanın "ihtiyaçları" — sayfaları, css/js/görsel varlıkları,
 * kullanıcı verisi ve betikleri — uygulama silinene kadar yaşar:
 *
 *   files/miniapps/web/<appId>/
 *     ├─ index.html          (AI/elle üretilen giriş sayfası — HTML dosyası)
 *     ├─ assets/             (css, js, resim, font … uygulamanın kendi dosyaları)
 *     ├─ data/               (uygulamanın kalıcı verisi — json/csv/not)
 *     ├─ scripts.json        (betik tanımları — MiniAppScripts)
 *     └─ … (kelimenin kendisi: sayfalar aynı klasörde de durabilir)
 *
 * Relative yollar (`css/app.css`, `data/notes.json`) doğrudan bu klasöre
 * çözülür; `file://` WebView'da göreli kaynaklar böylece çalışır.
 * Yol güvenliği: `..` / ayraç içeren adlar reddedilir (klasör dışına yazılmaz).
 */
object MiniAppStorage {

    data class Stats(val fileCount: Int = 0, val bytes: Long = 0L, val hasIndex: Boolean = false)

    fun appDir(context: Context, appId: String): File {
        val safe = appId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        return File(context.applicationContext.filesDir, "miniapps/web/$safe")
    }

    /** Klasör yapısını hazırlar: assets/ ve data/. */
    fun ensure(context: Context, appId: String): File {
        val dir = appDir(context, appId)
        File(dir, "assets").mkdirs()
        File(dir, "data").mkdirs()
        return dir
    }

    fun assetsDir(context: Context, appId: String): File = ensure(context, appId).let { File(it, "assets") }
    fun dataDir(context: Context, appId: String): File = ensure(context, appId).let { File(it, "data") }

    private fun safeRel(rel: String): String? {
        val r = rel.trim().replace('\\', '/')
        if (r.isEmpty() || r.startsWith("/")) return null
        if (r.split('/').any { it == ".." }) return null
        return r
    }

    /** Uygulama klasörüne göreli dosya yazar (klasör yoksa oluşturur). */
    fun write(context: Context, appId: String, rel: String, content: String): File? {
        val safe = safeRel(rel) ?: return null
        val root = ensure(context, appId)
        val f = File(root, safe)
        if (!f.canonicalPath.startsWith(root.canonicalPath)) return null
        f.parentFile?.mkdirs()
        f.writeText(content)
        return f
    }

    /** Uygulama klasörüne göreli dosyayı okur (yoksa null). */
    fun read(context: Context, appId: String, rel: String): String? {
        val safe = safeRel(rel) ?: return null
        val f = File(appDir(context, appId), safe)
        return if (f.isFile) runCatching { f.readText() }.getOrNull() else null
    }

    fun delete(context: Context, appId: String, rel: String): Boolean {
        val safe = safeRel(rel) ?: return false
        val f = File(appDir(context, appId), safe)
        return f.isFile && f.delete()
    }

    /** Klasördeki tüm dosyaların göreli yolları (assets/ data/ index.html …). */
    fun list(context: Context, appId: String): List<String> {
        val root = appDir(context, appId)
        if (!root.isDirectory) return emptyList()
        return root.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(root).path.replace('\\', '/') }
            .filter { !it.startsWith("scripts.json") }
            .sorted()
            .toList()
    }

    fun stats(context: Context, appId: String): Stats = runCatching {
        val root = appDir(context, appId)
        if (!root.isDirectory) return Stats()
        val files = root.walkTopDown().filter { it.isFile }.toList()
        Stats(
            fileCount = files.size,
            bytes = files.sumOf { it.length() },
            hasIndex = File(root, "index.html").isFile,
        )
    }.getOrDefault(Stats())

    /** Uygulama silinince klasörünü de kaldır. */
    fun remove(context: Context, appId: String) {
        runCatching { appDir(context, appId).deleteRecursively() }
    }
}
