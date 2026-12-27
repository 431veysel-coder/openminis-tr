package com.openminis.app.uipatch

import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-runtime-ui-patch] Derlemesiz arayüz yaması.
 *
 * Kullanıcı "sohbet ekranında şu butonu istiyorum" / "şu yazı değişsin" /
 * "buraya bir not koy" dediğinde ajan bu kaydı yazar; ekran bir sonraki
 * yeniden çizimde gösterir. APK yeniden derlenmez, Compose kodu değişmez —
 * yalnız veri (JSON) değişir.
 *
 * Türler ([kind]):
 *  - `chip`    : dokunulabilir düğme (simge + etiket + eylem)
 *  - `banner`  : tek satır metin şeridi
 *  - `note`    : başlık + gövde kartı (bilgi kutusu)
 *  - `section` : bölüm ayracı (kalın başlık + alt başlık)
 *
 * Alanlar:
 *  - [screen]  : "chat" | "git" | "settings" | "team" | "*"
 *  - [action]  : "prompt" (sohbete istem) | "route" | "url" | "copy" | "none"
 *  - [value]   : eylem gövdesi (prompt metni / rota / URL / kopyalanacak metin)
 *  - [body]    : note/section için açıklama satırı
 *  - [color]   : "default" | "accent" | "success" | "warn" | "danger"
 *  - [order]   : aynı ekranda sıralama (küçük önce)
 */
data class UiPatch(
    val id: String,
    val screen: String,
    val kind: String,
    val label: String,
    val icon: String,
    val action: String,
    val value: String,
    val body: String = "",
    val color: String = "default",
    val enabled: Boolean = true,
    val order: Int = 100,
) {
    fun isValid(): Boolean =
        screen in SCREENS && kind in KINDS && action in ACTIONS &&
            label.isNotBlank() && label.length <= 120 && value.length <= 4000

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("screen", screen)
        .put("kind", kind)
        .put("label", label)
        .put("icon", icon)
        .put("action", action)
        .put("value", value)
        .put("body", body)
        .put("color", color)
        .put("enabled", enabled)
        .put("order", order)

    companion object {
        val SCREENS = listOf("chat", "git", "settings", "team", "*")
        // [T-ui-patch-icon-catalog] yeni türler: icon (tek başına simge düğmesi), divider (ayraç)
        val KINDS = listOf("chip", "banner", "note", "section", "icon", "divider")
        // [T-ui-patch-icon-catalog] miniapp: mini uygulama çekmecesindeki bir uygulamayı başlatır
        val ACTIONS = listOf("prompt", "route", "url", "copy", "none", "miniapp")
        // UiPatchIcons.NAMES ile aynı liste (tek kaynak: katalog; burada yalnız izin doğrulaması için)
        val ICONS = listOf(
            "spark", "bolt", "star", "code", "bug", "play", "flag", "light", "book", "chat", "check",
            "close", "delete", "edit", "search", "settings", "build", "widgets", "extension", "folder",
            "home", "info", "warning", "lock", "person", "palette", "camera", "photo", "share", "upload",
            "refresh", "timer", "mic", "terminal", "storage", "party", "more", "school", "bell", "eye", "doc",
        )
        val COLORS = listOf("default", "accent", "success", "warn", "danger")

        fun fromJson(o: JSONObject): UiPatch? = runCatching {
            UiPatch(
                id = o.optString("id"),
                screen = o.optString("screen", "chat"),
                kind = o.optString("kind", "chip"),
                label = o.optString("label"),
                icon = o.optString("icon", "spark"),
                action = o.optString("action", "prompt"),
                value = o.optString("value"),
                body = o.optString("body", ""),
                color = o.optString("color", "default"),
                enabled = o.optBoolean("enabled", true),
                order = o.optInt("order", 100),
            )
        }.getOrNull()
    }
}

object UiPatchCodec {
    fun encode(list: List<UiPatch>): String {
        val arr = JSONArray()
        for (p in list) arr.put(p.toJson())
        return arr.toString()
    }

    fun decode(raw: String): List<UiPatch> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<UiPatch>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            UiPatch.fromJson(o)?.let { out += it }
        }
        return out
    }

    /** Dosya yansısı: {"version":1,"patches":[...],"texts":{"key":"yeni metin"}} */
    fun encodeBundle(patches: List<UiPatch>, texts: Map<String, String>): String =
        JSONObject()
            .put("version", 1)
            .put("patches", JSONArray().apply { patches.forEach { put(it.toJson()) } })
            .put("texts", JSONObject().apply { texts.forEach { (k, v) -> put(k, v) } })
            .toString(2)

    fun decodeBundle(raw: String): Pair<List<UiPatch>, Map<String, String>> {
        if (raw.isBlank()) return emptyList<UiPatch>() to emptyMap()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList<UiPatch>() to emptyMap()
        val patches = mutableListOf<UiPatch>()
        root.optJSONArray("patches")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { o -> UiPatch.fromJson(o)?.let { patches += it } }
        }
        val texts = mutableMapOf<String, String>()
        root.optJSONObject("texts")?.let { o ->
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = o.optString(k)
                if (k.isNotBlank() && v.isNotBlank()) texts[k] = v
            }
        }
        return patches to texts
    }
}
