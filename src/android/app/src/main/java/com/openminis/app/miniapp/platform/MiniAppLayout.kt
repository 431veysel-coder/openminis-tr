package com.openminis.app.miniapp.platform

import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-miniapp-platform] JSON tabanlı layout modeli.
 *
 * MiniApp `minis.ui.setLayout({...})` ile bir ağaç verir; Compose renderer
 * ([com.openminis.app.ui.miniapp.MiniAppLayoutRenderer]) bunu önceden
 * stillendirilmiş bileşenlere çevirir. Etkileşimler node `id`'si ile
 * `onAction(id, value)` JS fonksiyonuna gider.
 *
 * Desteklenen türler: column, row, text, button, card, textfield, list, image,
 * badge, switch, slider, progress, chip, tabs, menu, divider, spacer, dialog,
 * bottomsheet.
 */
object MiniAppLayout {

    const val MAX_NODES = 400
    const val MAX_DEPTH = 12

    val TYPES = setOf(
        "column", "row", "text", "button", "card", "textfield", "list", "image",
        "badge", "switch", "slider", "progress", "chip", "tabs", "menu",
        "divider", "spacer", "dialog", "bottomsheet",
    )

    /** Parse + doğrula; hatalıysa boşliste ve hata döner. */
    fun parse(raw: String): Pair<JSONObject?, String?> = runCatching {
        val o = JSONObject(raw)
        var count = 0
        fun walk(n: JSONObject, depth: Int): String? {
            if (depth > MAX_DEPTH) return "layout iç içe geçme sınırı (${MAX_DEPTH}) aşıldı"
            val t = n.optString("type")
            if (t !in TYPES) return "bilinmeyen bileşen türü: $t"
            count++
            if (count > MAX_NODES) return "layout düğüm sınırı (${MAX_NODES}) aşıldı"
            // Yalnız `children` alt düğümlerdir; `items`/`tabs` veri satırlarıdır
            // (list, tabs, menu) — tip alanı taşımaz, düğüm olarak doğrulanmaz.
            val children = n.optJSONArray("children")
            if (children != null) {
                for (i in 0 until children.length()) {
                    val c = children.optJSONObject(i) ?: continue
                    walk(c, depth + 1)?.let { return it }
                }
            }
            return null
        }
        val root = o.optJSONObject("root") ?: o
        if (root.optString("type").isEmpty()) {
            val body = o.optJSONArray("body")
            if (body != null) {
                for (i in 0 until body.length()) {
                    val c = body.optJSONObject(i) ?: continue
                    walk(c, 1)?.let { return Pair(null, it) }
                }
                return Pair(o, null)
            }
            return Pair(null, "layout 'type' veya 'body' içermeli")
        }
        Pair(o, walk(root, 0))
    }.getOrElse { Pair(null, "geçersiz JSON: ${it.message}") }

    /** Yeni bir boş layout iskeleti (şablon uygulamalar için). */
    fun skeleton(title: String): JSONObject = JSONObject()
        .put("title", title)
        .put("theme", "auto")
        .put("body", JSONArray())
}
