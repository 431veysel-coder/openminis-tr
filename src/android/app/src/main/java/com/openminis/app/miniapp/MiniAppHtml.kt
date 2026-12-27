package com.openminis.app.miniapp

import android.content.Context
import android.webkit.WebView
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * [T-miniapp-library] Web mini uygulamasının HTML'i nereden gelecek?
 *
 * Sıra:
 *  1. `value` doğrudan HTML içeriyorsa (`<html`, `<!doctype`) → satır içi
 *  2. `minis://workspace/<yol>` / `minis://shared/<yol>` → `filesDir/…` altına çöz
 *  3. Mutlak dosya yolu (`/…/index.html`) → dosya var mı?
 *  4. `files/miniapps/web/<appId>/index.html` → mini uygulama üreticisinin
 *     (MiniAppBuilder) yazdığı varsayılan dizin
 */
object MiniAppHtml {

    data class Resolved(
        val file: File? = null,
        val html: String? = null,
        /** Satır içi HTML için göreli kaynakların tabanı (uygulama depo klasörü). */
        val baseUrl: String? = null,
    ) {
        fun loadInto(wv: WebView) {
            when {
                file != null -> wv.loadUrl("file://" + file.absolutePath)
                html != null -> wv.loadDataWithBaseURL(baseUrl, html, "text/html", "utf-8", null)
            }
        }
    }

    fun resolve(context: Context, app: MiniApp, preferStorage: Boolean = false): Resolved? {
        val v = app.value.trim()
        if (v.startsWith("<")) return Resolved(html = v)
        // [T-miniapp-storage] Uygulamanın kendi kalıcı klasörü öncelikli:
        // files/miniapps/web/<id>/index.html (+ assets/ data/ yanında).
        if (preferStorage) {
            val own = File(MiniAppStorage.appDir(context, app.id), "index.html")
            if (own.isFile) return Resolved(file = own)
        }
        val direct = candidate(path = v, context = context, appId = app.id)
        if (direct != null) return Resolved(file = direct)
        // value bir klasör yoluysa index.html'ini dene
        val asDir = candidate(path = v, context = context, appId = app.id, isDir = true)
        return if (asDir != null) Resolved(file = asDir) else null
    }

    private fun candidate(path: String, context: Context, appId: String, isDir: Boolean = false): File? {
        val f = toFile(path, context, appId) ?: return null
        return if (isDir) File(f, "index.html").takeIf { it.isFile } else f.takeIf { it.isFile }
    }

    private fun toFile(path: String, context: Context, appId: String): File? {
        val p = path.trim()
        if (p.isEmpty()) return null
        if (p.startsWith("minis://")) {
            val rel = p.removePrefix("minis://").substringAfter("/")
            val base = when {
                p.startsWith("minis://workspace") -> File(context.filesDir, "workspace")
                p.startsWith("minis://shared") -> File(context.filesDir, "shared")
                else -> File(context.filesDir, "workspace")
            }
            return File(base, rel)
        }
        if (p.startsWith("/")) return File(p)
        return File(context.filesDir, "miniapps/web/$appId/$p")
    }

    /** Satır içi HTML için data URL üretir (WebView.loadUrl ile kullanılabilir). */
    fun dataUrl(html: String): String =
        "data:text/html;charset=utf-8," + URLEncoder.encode(html, StandardCharsets.UTF_8.name())
}
