package com.openminis.app.appmap

import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-app-map-editable] Değiştirilebilir uygulama haritası — saf belge işlemleri.
 *
 * Harita kaynağı: `assets/canvas/app-map-screens.json` (üretilmiş katalog).
 * Oturum çalışma alanındaki `designer/app-map/screens.json` kopyası varsa
 * Tuval ekranı onu okur ([com.openminis.app.ui.canvas.CanvasAppMap]).
 * Bu dosya o kopyayı düzenleyen saf fonksiyonları taşır; Android bağımlılığı
 * yok, JVM testinde doğrulanır.
 *
 * Eklenen alan: `note` — ekran hakkında serbest not (haritada okunur).
 */
data class AppMapEntry(
    val id: String,
    val route: String,
    val title: String,
    val sourceFile: String,
    val buttons: List<String>,
    val texts: List<String>,
    val note: String = "",
)

object AppMapDoc {

    fun parse(json: String): List<AppMapEntry> {
        if (json.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<AppMapEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out += AppMapEntry(
                id = o.optString("id"),
                route = o.optString("route"),
                title = o.optString("title"),
                sourceFile = o.optString("sourceFile"),
                buttons = o.optJSONArray("buttons").stringList(),
                texts = o.optJSONArray("texts").stringList(),
                note = o.optString("note"),
            )
        }
        return out
    }

    private fun JSONArray?.stringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { i -> optString(i).takeIf { it.isNotBlank() } }
    }

    fun encode(list: List<AppMapEntry>): String {
        val arr = JSONArray()
        for (e in list) {
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("route", e.route)
                    .put("title", e.title)
                    .put("sourceFile", e.sourceFile)
                    .put("buttons", JSONArray(e.buttons))
                    .put("texts", JSONArray(e.texts))
                    .apply { if (e.note.isNotBlank()) put("note", e.note) },
            )
        }
        return arr.toString()
    }

    /** Katalogun kısa görünümü — "ne var ne yok" listesi. */
    fun overview(list: List<AppMapEntry>, withNotes: Boolean = false): String =
        list.joinToString("\n") { e ->
            val extra = if (e.buttons.isNotEmpty()) " · ${e.buttons.size} düğme" else ""
            val note = if (withNotes && e.note.isNotBlank()) " · not: ${e.note.take(60)}" else ""
            "${e.id} · ${e.title} · ${e.route}$extra$note"
        }

    fun search(list: List<AppMapEntry>, query: String): List<AppMapEntry> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return list
        return list.filter { e ->
            e.id.lowercase().contains(q) || e.title.lowercase().contains(q) ||
                e.route.lowercase().contains(q) || e.sourceFile.lowercase().contains(q) ||
                e.note.lowercase().contains(q) ||
                e.buttons.any { it.lowercase().contains(q) } || e.texts.any { it.lowercase().contains(q) }
        }
    }

    /** Alan seçenekleri: verilmeyen alanlar korunur. */
    data class Edit(
        val title: String? = null,
        val route: String? = null,
        val note: String? = null,
        val buttons: List<String>? = null,
        val texts: List<String>? = null,
    )

    /** [id] eşleşen girdiyi düzenler; bulunamazsa null. Yeni kopyayı döndürür. */
    fun applyEdit(list: List<AppMapEntry>, id: String, edit: Edit): List<AppMapEntry>? {
        if (list.none { it.id == id }) return null
        return list.map { e ->
            if (e.id != id) e else e.copy(
                title = edit.title?.trim()?.takeIf { it.isNotEmpty() } ?: e.title,
                route = edit.route?.trim()?.takeIf { it.isNotEmpty() } ?: e.route,
                note = edit.note ?: e.note,
                buttons = edit.buttons ?: e.buttons,
                texts = edit.texts ?: e.texts,
            )
        }
    }

    /** Yeni bir özel girdi ekler (id çakışırsa değiştirmez). */
    fun add(list: List<AppMapEntry>, entry: AppMapEntry): List<AppMapEntry>? {
        if (entry.id.isBlank() || list.any { it.id == entry.id }) return null
        return list + entry
    }

    fun remove(list: List<AppMapEntry>, id: String): List<AppMapEntry>? =
        if (list.none { it.id == id }) null else list.filterNot { it.id == id }
}
