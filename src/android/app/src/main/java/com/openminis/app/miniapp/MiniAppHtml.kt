package com.openminis.app.miniapp

import android.content.Context
import android.webkit.WebView
import androidx.webkit.WebViewAssetLoader
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * [T-miniapp-library] [T-miniapp-webview-hardening] Web mini uygulamasının
 * HTML'i nereden gelecek ve WebView'a nasıl güvenle yüklenecek?
 *
 * Sıra:
 *  1. `value` doğrudan HTML içeriyorsa (`<html`, `<!doctype`) → satır içi
 *  2. `minis://workspace/<yol>` / `minis://shared/<yol>` → `filesDir/…` altına çöz
 *  3. Mutlak dosya yolu (`/…/index.html`) → yalnızca uygulamanın kendi
 *     `filesDir` ağacı içindeyse kabul edilir
 *  4. `files/miniapps/web/<appId>/index.html` → mini uygulama üreticisinin
 *     (MiniAppBuilder) yazdığı varsayılan dizin
 *
 * Güvenlik: dosyalar `file://` ile değil, [WebViewAssetLoader] üzerinden
 * `https://appassets.androidplatform.net/` sanal kökeniyle servis edilir;
 * WebView'da `allowFileAccess` / `allowContentAccess` kapalıdır. Böylece
 * model tarafından üretilen HTML/JS uygulama dizinindeki dosyaları
 * `file://` üzerinden okuyamaz, yalnızca kendi kaynak ağacına erişir.
 */
object MiniAppHtml {

    const val ASSET_HOST = "appassets.androidplatform.net"
    private const val ASSET_BASE = "https://$ASSET_HOST/"

    data class Resolved(
        val file: File? = null,
        val html: String? = null,
        /** Satır içi HTML için göreli kaynakların tabanı. */
        val baseUrl: String? = null,
    ) {
        /** WebView'ın açacağı başlangıç adresi (asset kökeni ya da data/base). */
        fun startUrl(): String? = when {
            file != null -> ASSET_BASE + android.net.Uri.encode(file.name)
            html != null -> null // loadHtmlInto kullanır
            else -> null
        }

        /** Dosya kaynaklı içerik için asset loader; satır içi HTML'de null. */
        fun assetLoader(context: Context): WebViewAssetLoader? {
            val f = file ?: return null
            val root = f.parentFile ?: return null
            return WebViewAssetLoader.Builder()
                .addPathHandler("/", WebViewAssetLoader.InternalStoragePathHandler(context, root))
                .build()
        }

        /** WebView'a içeriği yükler (güvenli yolla). */
        fun loadInto(wv: WebView, context: Context) {
            val url = startUrl()
            if (url != null) {
                wv.loadUrl(url)
            } else if (html != null) {
                wv.loadDataWithBaseURL(baseUrl ?: ASSET_BASE, html, "text/html", "utf-8", null)
            }
        }
    }

    /** Yalnızca kendi asset kökenimize ve `about:` sayfalarına gezinmeye izin verir. */
    fun allowNavigation(url: String?): Boolean = isAllowedNavigationUrl(url)

    /** [T-miniapp-webview-hardening] Saf (Android'siz) gezinme kuralı — birim testli. */
    internal fun isAllowedNavigationUrl(url: String?): Boolean {
        val u = url?.trim().orEmpty().lowercase()
        if (u.isEmpty()) return false
        if (u.startsWith("about:")) return true
        val sep = u.indexOf("://")
        if (sep <= 0 || u.substring(0, sep) != "https") return false
        val rest = u.substring(sep + 3)
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringAfterLast('@').substringBefore(':')
        return host == ASSET_HOST
    }

    /** [T-miniapp-webview-hardening] Verilen dosya kök dizinin (veya altının) içinde mi? */
    internal fun isWithinRoot(root: File, candidate: File): Boolean {
        val r = runCatching { root.canonicalFile }.getOrNull() ?: return false
        val c = runCatching { candidate.canonicalFile }.getOrNull() ?: return false
        return c.path == r.path || c.path.startsWith(r.path + File.separator)
    }

    fun resolve(context: Context, app: MiniApp, preferStorage: Boolean = false): Resolved? {
        val v = app.value.trim()
        if (v.startsWith("<")) return Resolved(html = v)
        // [T-miniapp-storage] Uygulamanın kendi kalıcı klasörü öncelikli:
        // files/miniapps/web/<id>/index.html (+ assets/ data/ yanında).
        if (preferStorage) {
            // [T-miniapp-04-kalan] v2 `code/index.html` da kabul (v1 kök fallback).
            MiniAppStorage.resolve(context, app.id, "index.html")?.let { return Resolved(file = it) }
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
        val filesRoot = context.filesDir.canonicalFile
        val f: File = when {
            p.startsWith("minis://") -> {
                val rel = p.removePrefix("minis://").substringAfter("/")
                val base = when {
                    p.startsWith("minis://shared") -> File(context.filesDir, "shared")
                    else -> File(context.filesDir, "workspace")
                }
                File(base, rel)
            }
            p.startsWith("/") -> File(p)
            else -> File(context.filesDir, "miniapps/web/$appId/$p")
        }
        // [T-miniapp-webview-hardening] filesDir dışına taşan yollar reddedilir.
        if (!isWithinRoot(filesRoot, f)) return null
        return runCatching { f.canonicalFile }.getOrNull()
    }

    /** Satır içi HTML için data URL üretir (WebView.loadUrl ile kullanılabilir). */
    fun dataUrl(html: String): String =
        "data:text/html;charset=utf-8," + URLEncoder.encode(html, StandardCharsets.UTF_8.name())

}
