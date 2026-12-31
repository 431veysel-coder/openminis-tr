package com.openminis.app.miniapp.platform

import android.content.Context
import com.openminis.app.miniapp.MiniAppStorage
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-miniapp-v2-settings] Manifest `settings` şeması + `config/settings.json`.
 *
 * v2 sözleşmesi (`atolye/02-sozlesme/02-manifest-v2.md` §4): manifest her ayarı
 * `{ key, type: int|string|bool|enum, default, min?, max?, values?, maxLength? }`
 * olarak tanımlar; kullanıcı (ayar formu) ve ajan (`app.settings.set` /
 * `miniapp_platform.configure`) aynı dosyayı şemaya göre yazar.
 */
data class MiniAppSettingDef(
    val key: String,
    val type: String,
    /** Varsayılan değerin JSON metin karşılığı ("" → tipin doğal varsayılanı). */
    val default: String = "",
    val min: Int? = null,
    val max: Int? = null,
    val values: List<String> = emptyList(),
    val maxLength: Int = MiniAppLimits.SETTINGS_STRING_MAX,
) {
    fun toJson(): JSONObject {
        val o = JSONObject().put("key", key).put("type", type)
        if (default.isNotEmpty()) o.put("default", default)
        min?.let { o.put("min", it) }
        max?.let { o.put("max", it) }
        if (values.isNotEmpty()) o.put("values", JSONArray(values))
        if (type == "string") o.put("maxLength", maxLength)
        return o
    }
}

object MiniAppSettings {
    private const val FILE = "config/settings.json"
    private val KEY_RE = Regex("^[a-z][a-zA-Z0-9_]{0,31}$")
    val TYPES: Set<String> = setOf("int", "string", "bool", "enum")

    // ---- manifest şeması ----

    fun parseArray(arr: JSONArray?): List<MiniAppSettingDef> {
        val out = ArrayList<MiniAppSettingDef>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val values = ArrayList<String>()
            o.optJSONArray("values")?.let { a -> for (j in 0 until a.length()) values += a.optString(j) }
            out += MiniAppSettingDef(
                key = o.optString("key"),
                type = o.optString("type").lowercase(),
                default = o.optString("default", ""),
                min = if (o.has("min")) o.optInt("min") else null,
                max = if (o.has("max")) o.optInt("max") else null,
                values = values,
                maxLength = o.optInt("maxLength", MiniAppLimits.SETTINGS_STRING_MAX)
                    .coerceIn(1, 4096),
            )
        }
        return out
    }

    fun toJsonArray(defs: List<MiniAppSettingDef>): JSONArray {
        val a = JSONArray()
        defs.forEach { a.put(it.toJson()) }
        return a
    }

    /** Manifest doğrulaması: dönen liste boşsa şema geçerlidir. */
    fun validateDefs(defs: List<MiniAppSettingDef>): List<String> {
        val errs = ArrayList<String>()
        if (defs.size > MiniAppLimits.SETTINGS_KEYS) {
            errs += "settings en fazla ${MiniAppLimits.SETTINGS_KEYS} anahtar olabilir"
        }
        val seen = HashSet<String>()
        for (d in defs) {
            if (!KEY_RE.matches(d.key)) errs += "ayar anahtarı geçersiz: ${d.key}"
            if (!seen.add(d.key)) errs += "ayar anahtarı tekrar ediyor: ${d.key}"
            if (d.type !in TYPES) errs += "ayar türü bilinmiyor: ${d.type} (${d.key})"
            when (d.type) {
                "int" -> {
                    val lo = d.min ?: -Int.MAX_VALUE
                    val hi = d.max ?: Int.MAX_VALUE
                    if (lo > hi) errs += "ayar aralığı geçersiz: ${d.key} (min>max)"
                }
                "enum" -> {
                    if (d.values.isEmpty()) errs += "enum ayar değer listesi boş: ${d.key}"
                    if (d.default.isNotEmpty() && d.default !in d.values) {
                        errs += "enum varsayılanı listede değil: ${d.key}"
                    }
                }
                "string" -> {
                    if (d.maxLength < 1 || d.maxLength > 4096) errs += "string maxLength geçersiz: ${d.key}"
                }
            }
        }
        return errs
    }

    // ---- config dosyası ----

    fun read(context: Context, appId: String): JSONObject {
        val raw = MiniAppStorage.read(context, appId, FILE) ?: return JSONObject()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun write(context: Context, appId: String, o: JSONObject) {
        MiniAppStorage.write(context, appId, FILE, o.toString())
    }

    /** Şemadaki varsayılanlar + kayıtlı değerler. */
    fun effective(context: Context, appId: String, manifest: MiniAppManifest?): JSONObject {
        val out = JSONObject()
        val defs = manifest?.settings ?: emptyList()
        for (d in defs) {
            when (d.type) {
                "int" -> out.put(d.key, d.default.toIntOrNull() ?: 0)
                "bool" -> out.put(d.key, d.default == "true" || d.default == "1")
                "enum" -> out.put(d.key, d.default)
                else -> out.put(d.key, d.default)
            }
        }
        val saved = read(context, appId)
        val keys = saved.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out.put(k, saved.opt(k))
        }
        return out
    }

    /**
     * Tek ayar yazar. Dönüş `null` = başarı; aksi halde kullanıcıya/ajana
     * gösterilecek hata metni (`INVALID_ARGS` nedeni).
     */
    fun set(context: Context, appId: String, manifest: MiniAppManifest?, key: String, value: Any?): String? {
        val def = manifest?.settings?.firstOrNull { it.key == key }
            ?: return "bilinmeyen ayar: $key"
        val normalized: Any = when (def.type) {
            "int" -> {
                val n = when (value) {
                    is Number -> value.toInt()
                    is String -> value.trim().toIntOrNull()
                    else -> null
                } ?: return "ayar '${def.key}' için tamsayı gerekli"
                val lo = def.min ?: Int.MIN_VALUE
                val hi = def.max ?: Int.MAX_VALUE
                if (n < lo || n > hi) return "ayar '${def.key}' aralık dışı: $lo..$hi"
                n
            }
            "bool" -> when (value) {
                is Boolean -> value
                is String -> when (value.lowercase()) {
                    "true", "1", "on", "evet" -> true
                    "false", "0", "off", "hayır" -> false
                    else -> return "ayar '${def.key}' için doğru/yanlış gerekli"
                }
                else -> return "ayar '${def.key}' için doğru/yanlış gerekli"
            }
            "enum" -> {
                val s = value?.toString() ?: return "ayar '${def.key}' için değer gerekli"
                if (s !in def.values) return "ayar '${def.key}' şu değerlerden biri olmalı: ${def.values.joinToString(", ")}"
                s
            }
            else -> {
                val s = value?.toString() ?: return "ayar '${def.key}' için metin gerekli"
                if (s.length > def.maxLength) return "ayar '${def.key}' çok uzun (en fazla ${def.maxLength})"
                s
            }
        }
        val cur = read(context, appId)
        cur.put(key, normalized)
        write(context, appId, cur)
        MiniAppAudit.record(context, appId, "config.change", "$key=${MiniAppSecretMask.mask(normalized.toString())}")
        return null
    }

    /** Tüm ayarları manifest şemasından sıfırlar (config dosyası silinir). */
    fun reset(context: Context, appId: String) {
        MiniAppStorage.delete(context, appId, FILE)
    }
}
