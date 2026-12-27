package com.openminis.app.uipatch

import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-runtime-ui-patch] Derlemesiz arayüz yaması.
 *
 * Kullanıcı "sohbet ekranında şu butonu istiyorum" dediğinde ajan bu kaydı
 * yazar; ekran bir sonraki yeniden çizimde butonu gösterir. APK yeniden
 * derlenmez, Compose kodu değişmez — yalnız veri (JSON) değişir.
 *
 * Alanlar:
 *  - [screen]  : "chat" | "git" | "*" (her ekran)
 *  - [kind]    : "chip" (düğme) | "banner" (metin şeridi)
 *  - [label]   : ekranda görünen metin
 *  - [icon]    : simge anahtarı (spark|bolt|star|code|bug|play|flag|light|book|chat|check)
 *  - [action]  : "prompt" (sohbete istem gönder) | "route" (minis://route/<value>) | "url" (tarayıcı)
 *  - [value]   : eylem gövdesi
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
    val enabled: Boolean = true,
    val order: Int = 100,
) {
    fun isValid(): Boolean =
        screen in SCREENS && kind in KINDS && action in ACTIONS &&
            label.isNotBlank() && label.length <= 40 && value.length <= 4000
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("screen", screen)
        .put("kind", kind)
        .put("label", label)
        .put("icon", icon)
        .put("action", action)
        .put("value", value)
        .put("enabled", enabled)
        .put("order", order)

    companion object {
        val SCREENS = listOf("chat", "git", "*")
        val KINDS = listOf("chip", "banner")
        val ACTIONS = listOf("prompt", "route", "url")
        val ICONS = listOf("spark", "bolt", "star", "code", "bug", "play", "flag", "light", "book", "chat", "check")

        fun fromJson(o: JSONObject): UiPatch? = runCatching {
            UiPatch(
                id = o.optString("id"),
                screen = o.optString("screen", "chat"),
                kind = o.optString("kind", "chip"),
                label = o.optString("label"),
                icon = o.optString("icon", "spark"),
                action = o.optString("action", "prompt"),
                value = o.optString("value"),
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
}
