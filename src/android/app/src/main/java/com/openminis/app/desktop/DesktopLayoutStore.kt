package com.openminis.app.desktop

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-desktop-layout-store] Masaüstü ikon düzeni kalıcılığı.
 *
 * `DesktopLayoutEngine`'nin saf hesabını besler: her öğe için sayfa/hücre/dock/
 * sabit/son kullanım bilgisi `desktop_layout` prefs'inde tek JSON alanında
 * durur. Bozuk kayıt → boş liste (çökme yok); yüklemede `compactPages` uygulanır.
 */
object DesktopLayoutStore {
    private const val PREFS = "desktop_layout"
    private const val KEY = "items"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): List<DesktopItem> {
        val raw = prefs(context).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                DesktopItem(
                    id = id,
                    title = o.optString("title", id),
                    page = o.optInt("page", 0),
                    col = o.optInt("col", 0),
                    row = o.optInt("row", 0),
                    dock = o.optBoolean("dock", false),
                    pinned = o.optBoolean("pinned", false),
                    lastUsedAtMs = o.optLong("lastUsedAtMs", 0L),
                )
            }
        }.getOrDefault(emptyList()).let { DesktopLayoutEngine.compactPages(it) }
    }

    fun save(context: Context, items: List<DesktopItem>) {
        val arr = JSONArray()
        items.forEach { it ->
            arr.put(
                JSONObject()
                    .put("id", it.id).put("title", it.title)
                    .put("page", it.page).put("col", it.col).put("row", it.row)
                    .put("dock", it.dock).put("pinned", it.pinned)
                    .put("lastUsedAtMs", it.lastUsedAtMs),
            )
        }
        prefs(context).edit().putString(KEY, arr.toString()).apply()
    }

    /**
     * Bilinen öğeleri korur, yeni öğeleri `placeNew` ile boş hücreye yerleştirir;
     * kaldırılmış öğelerin hücresi boşa çıkar. Sonuç kalıcı yazılır.
     */
    fun sync(context: Context, present: List<Pair<String, String>>): List<DesktopItem> {
        val existing = load(context)
        val byId = existing.associateBy { it.id }
        var out: List<DesktopItem> = existing.filter { e -> present.any { it.first == e.id } }
        present.forEach { (id, title) ->
            if (byId[id] == null) out += DesktopLayoutEngine.placeNew(out, id, title)
            else out = out.map { if (it.id == id && it.title != title) it.copy(title = title) else it }.toMutableList()
        }
        out = out.toList()
        save(context, out)
        return out
    }

    /** Dokunulan öğeyi "son kullanılan"a taşır (dock sırası ve RECENT için). */
    fun touch(context: Context, id: String, nowMs: Long = System.currentTimeMillis()): List<DesktopItem> {
        val out = load(context).map { if (it.id == id) it.copy(lastUsedAtMs = nowMs) else it }
        save(context, out)
        return out
    }

    /** Sabitleme (dock'ta önce) aç/kapat. */
    fun setPinned(context: Context, id: String, pinned: Boolean): List<DesktopItem> {
        val out = load(context).map { if (it.id == id) it.copy(pinned = pinned) else it }
        save(context, out)
        return out
    }
}
