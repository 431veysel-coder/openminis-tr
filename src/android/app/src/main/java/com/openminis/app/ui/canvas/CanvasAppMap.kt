package com.openminis.app.ui.canvas

import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-live-canvas-v2] Üçüncü mod: Uygulama Haritası. Katalog
 * `scripts/gen_app_map_catalog.py` ile kaynaktan üretilir
 * (`assets/canvas/app-map-screens.json`) ve `--check` ile bayatlaması denetlenir.
 * Kullanıcı bir ekranı seçer, "Şimdi" önizlemesini görür ve değişiklik isteğini
 * `designer/app-map/change-request.md` olarak yazar — uygulama kodu DEĞİŞMEZ.
 */
data class CanvasAppScreen(
    val id: String,
    val route: String,
    val title: String,
    val sourceFile: String,
    val buttons: List<String> = emptyList(),
    val texts: List<String> = emptyList(),
)

object CanvasAppMap {
    const val ASSET = "canvas/app-map-screens.json"
    const val WORKSPACE_CATALOG = "designer/app-map/screens.json"
    const val CHANGE_REQUEST = "designer/app-map/change-request.md"

    fun parse(json: String): List<CanvasAppScreen> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        CanvasAppScreen(
                            id = o.optString("id"),
                            route = o.optString("route"),
                            title = o.optString("title"),
                            sourceFile = o.optString("sourceFile"),
                            buttons = strings(o.optJSONArray("buttons")),
                            texts = strings(o.optJSONArray("texts")),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun strings(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        return (0 until a.length()).mapNotNull { i -> a.optString(i).takeIf { it.isNotBlank() } }
    }

    /** "Şimdi" önizleme HTML'i — katalogdan türetilmiş basit iskelet. */
    fun renderPreviewHtml(s: CanvasAppScreen): String {
        val sb = StringBuilder()
        sb.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        sb.append("<title>").append(esc(s.title)).append("</title>")
        sb.append("<style>body{margin:0;background:#0b0f14;color:#e6edf3;font-family:system-ui,sans-serif}")
        sb.append("header{padding:14px 16px;border-bottom:1px solid #1f2937;font-weight:600}")
        sb.append("section{padding:14px;display:grid;gap:8px}")
        sb.append(".btn{background:#111827;border-radius:10px;padding:10px 12px;font-size:14px}")
        sb.append(".note{opacity:.6;font-size:12px;padding:8px 16px}</style></head><body>")
        sb.append("<header>").append(esc(s.title)).append("</header><section>")
        for (b in s.buttons) sb.append("<div class=\"btn\">").append(esc(b)).append("</div>")
        sb.append("</section><div class=\"note\">route: ").append(esc(s.route))
        sb.append(" · ").append(esc(s.sourceFile)).append("</div></body></html>")
        return sb.toString()
    }

    /** Değişiklik isteği — "Bu bir önizlemedir, uygulamaya uygulanmadı" uyarısıyla. */
    fun changeRequestMarkdown(s: CanvasAppScreen, request: String, atMs: Long): String =
        "<!-- This is a preview only. The app code was NOT changed; a new build is required. -->\n" +
            "# Change request — ${s.title}\n\n" +
            "- screen: `#${s.id}` (${s.route})\n" +
            "- source: `${s.sourceFile}`\n" +
            "- at: $atMs\n\n" +
            "## Request\n${request.trim()}\n\n" +
            "## Status\nPreview only — not applied to the app. Real application needs a code change + CI build + APK update.\n"

    private fun esc(v: String): String =
        v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
