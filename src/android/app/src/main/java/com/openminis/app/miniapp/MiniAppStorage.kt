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

    /** Klasör yapısını hazırlar: assets/, data/, config/ (ve v2 `code/`). */
    fun ensure(context: Context, appId: String): File {
        val dir = appDir(context, appId)
        File(dir, "assets").mkdirs()
        File(dir, "data").mkdirs()
        // [T-miniapp-v2-layout] v2 ayarlar config/settings.json içinde yaşar.
        File(dir, "config").mkdirs()
        // [T-miniapp-04-kalan] v2 kod klasörü: main.js / index.html / lib/*.js
        // buraya taşınır; eski (kök) yerleşim okuma tarafında geçerli kalır.
        File(dir, "code").mkdirs()
        return dir
    }

    /** [T-miniapp-04-kalan] Kod klasörü (`<app>/code/`). */
    fun codeDir(context: Context, appId: String): File = File(ensure(context, appId), "code")

    /** [T-miniapp-04-kalan] Bu göreli yol kod dosyası mı (main.js, index.html, *.js, lib/<dosya>)? */
    fun isCodeRel(rel: String): Boolean {
        val r = rel.trim().replace('\\', '/')
        if (r.startsWith("code/")) return false
        val n = r.substringAfterLast('/').lowercase()
        return r.startsWith("lib/") || n == "main.js" || n == "index.html" || n.endsWith(".js") || n.endsWith(".mjs")
    }

    /** [T-miniapp-04-kalan] Kod dosyasının v2 yolu: `code/<rel>`. */
    fun codeRel(rel: String): String = "code/" + rel.trim().replace('\\', '/').removePrefix("code/")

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

    /** Uygulama klasörüne göreli dosyayı okur (yoksa null).
     *  [T-miniapp-04-kalan] v2: `code/` altındaki dosya da `rel` ile okunur —
     *  önce kök (v1 yerleşimi), sonra `code/` (v2 yerleşimi).
     */
    fun read(context: Context, appId: String, rel: String): String? {
        val safe = safeRel(rel) ?: return null
        val root = appDir(context, appId)
        // v2 yerleşimi (`code/`) önce, sonra v1 kök.
        if (!safe.startsWith("code/")) {
            val alt = File(File(root, "code"), safe)
            if (alt.isFile) return runCatching { alt.readText() }.getOrNull()
        }
        val f = File(root, safe)
        if (f.isFile) return runCatching { f.readText() }.getOrNull()
        return null
    }

    /** [T-miniapp-04-kalan] Dosyanın gerçek yeri: kök ya da `code/` (hangisi varsa). */
    fun resolve(context: Context, appId: String, rel: String): File? {
        val safe = safeRel(rel) ?: return null
        val root = appDir(context, appId)
        val cand = File(root, safe)
        if (cand.isFile) return cand
        val alt = File(File(root, "code"), safe)
        return if (alt.isFile) alt else null
    }

    /**
     * [T-miniapp-04-kalan] v1 → v2 kod taşıması: kökteki kod dosyaları
     * (`main.js`, `*.js`, `index.html`) ve `lib/` klasörü `code/` altına
     * taşınır. İdempotent: hedefte aynı ad varsa kök kopya bırakılmaz
     * (hedefteki kazanır), taşınan dosya sayısını döndürür.
     */
    fun moveCodeToCodeDir(context: Context, appId: String): Int {
        val root = appDir(context, appId)
        if (!root.isDirectory) return 0
        val code = codeDir(context, appId)
        var moved = 0
        val names = root.listFiles()?.filter { it.isFile } ?: emptyList()
        for (f in names) {
            val n = f.name.lowercase()
            val isCode = n == "main.js" || n == "index.html" || n.endsWith(".js") || n.endsWith(".mjs")
            if (!isCode) continue
            val dest = File(code, f.name)
            if (dest.exists()) {
                if (f.delete()) moved++
            } else if (f.renameTo(dest)) moved++
        }
        val lib = File(root, "lib")
        val libDest = File(code, "lib")
        if (lib.isDirectory) {
            if (!libDest.exists() && lib.renameTo(libDest)) moved++
            else {
                lib.listFiles()?.forEach { lf ->
                    if (lf.isFile) {
                        val d = File(libDest.apply { mkdirs() }, lf.name)
                        if (!d.exists() && lf.renameTo(d)) moved++
                    }
                }
            }
        }
        return moved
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

    /** [T-miniapp-04-kalan] Kod dosyalarını `code/` altında toplayan yardımcı. */
    fun codeFiles(context: Context, appId: String): List<String> =
        list(context, appId).filter { it.startsWith("code/") }

    fun stats(context: Context, appId: String): Stats = runCatching {
        val root = appDir(context, appId)
        if (!root.isDirectory) return Stats()
        val files = root.walkTopDown().filter { it.isFile }.toList()
        Stats(
            fileCount = files.size,
            bytes = files.sumOf { it.length() },
            hasIndex = resolve(context, appId, "index.html") != null,
        )
    }.getOrDefault(Stats())

    /** Uygulama silinince klasörünü de kaldır. */
    fun remove(context: Context, appId: String) {
        runCatching { appDir(context, appId).deleteRecursively() }
    }
}
