package com.openminis.app.miniapp.platform

import android.content.Context
import org.json.JSONObject

/**
 * [T-miniapp-platform] Çoklu dil desteği.
 *
 * Manifest `i18n` alanı: `{"en": {"todos": "Todos"}, "de": {...}}`.
 * `minis.i18n.t(key, fallback)` cihaz diline göre metin döndürür; dil yoksa
 * `en`, o da yoksa `fallback` (veya anahtarın kendisi). Layout alanlarında
 * `"@key"` biçiminde yazılan metinler render öncesi de çevrilebilir
 * (`localizeLayout`).
 */
object MiniAppI18n {

    fun bundle(context: Context, appId: String): JSONObject =
        MiniAppPlatformStore.manifest(context, appId)?.i18n ?: JSONObject()

    fun deviceLang(): String = java.util.Locale.getDefault().language.ifBlank { "en" }

    fun translate(context: Context, appId: String, key: String, fallback: String? = null): String {
        val b = bundle(context, appId)
        val lang = deviceLang()
        val candidates = listOf(lang, lang.substringBefore('-'), "en")
        for (c in candidates) {
            val table = b.optJSONObject(c) ?: continue
            if (table.has(key)) return table.optString(key)
        }
        return fallback ?: key
    }

    /** Layout içindeki "@anahtar" metinlerini çevirir (yerinde geliştirilmiş kopya döner). */
    fun localizeJson(context: Context, appId: String, node: JSONObject): JSONObject {
        val out = JSONObject(node.toString())
        localize(context, appId, out)
        return out
    }

    private fun localize(context: Context, appId: String, o: JSONObject) {
        for (k in listOf("text", "label", "title", "subtitle", "placeholder", "empty")) {
            val v = o.optString(k)
            if (v.startsWith("@")) o.put(k, translate(context, appId, v.substring(1), v))
        }
        o.optJSONArray("children")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { localize(context, appId, it) }
        }
        o.optJSONArray("items")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { localize(context, appId, it) }
        }
        o.optJSONObject("root")?.let { localize(context, appId, it) }
        o.optJSONArray("body")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { localize(context, appId, it) }
        }
    }

    /** Manifest'e i18n sözlüğü eklenmiş kopya. */
    fun withI18n(m: MiniAppManifest, table: Map<String, Map<String, String>>): MiniAppManifest {
        val o = m.toJson()
        val root = JSONObject()
        table.forEach { (lang, kv) -> root.put(lang, JSONObject(kv)) }
        o.put("i18n", root)
        return MiniAppManifest.parse(o)
    }
}
