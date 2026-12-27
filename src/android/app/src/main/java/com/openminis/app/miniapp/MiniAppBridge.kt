package com.openminis.app.miniapp

import android.content.Context
import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-miniapp-bridge] Mini uygulama JS köprüsü — "derlemesiz uygulama" katmanının
 * eksik parçası.
 *
 * Mini uygulama HTML/JS/CSS tek dosyadır ve derleme gerektirmez; ancak bugüne
 * kadar WebView içindeki JS, uygulamanın hiçbir yeteneğine ulaşamıyordu
 * (yalnız DOM vardı). Bu köprü, izin verilen dar bir yöntem listesini
 * `window.__minis__.call(method, argsJson)` üzerinden açar:
 *
 *  - `info`               → { id, name, version }
 *  - `storage.get`        → data/kv.json içinden anahtar okur
 *  - `storage.set`        → anahtarı yazar (kv.json)
 *  - `files.list`         → uygulama klasöründeki göreli yollar
 *  - `files.read`         → göreli dosya metni (üst sınır 256 KB)
 *  - `files.write`        → göreli dosya yazar (üst sınır 512 KB)
 *  - `files.delete`       → göreli dosyayı siler
 *
 * Güvenlik:
 *  - Köprü **uygulama başına varsayılan kapalıdır** ([enabled] prefs anahtarı).
 *  - Tüm dosya yolları [MiniAppStorage] üzerinden geçer → `..` / mutlak yol
 *    reddedilir, uygulamanın kendi klasörü dışına çıkılamaz.
 *  - Bilinmeyen yöntem çalıştırılmaz; `{"ok":false,"error":"..."}` döner.
 *  - Yöntemler yalnız veri/fs üzerinedir; kabuk, ağ, route açma YOKTUR.
 */
object MiniAppBridge {

    const val BRIDGE_NAME = "__minis__"
    private const val PREFS = "miniapp_bridge"
    private const val KEY_PREFIX = "on_"
    private const val MAX_READ_CHARS = 256 * 1024
    private const val MAX_WRITE_CHARS = 512 * 1024
    private const val KV_FILE = "data/kv.json"

    /** İzin verilen yöntem adları — tek kaynak (doküman + test + dağıtıcı). */
    val METHODS: Set<String> = setOf(
        "info",
        "storage.get", "storage.set",
        "files.list", "files.read", "files.write", "files.delete",
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context, appId: String): Boolean =
        prefs(context).getBoolean(KEY_PREFIX + appId, false)

    fun setEnabled(context: Context, appId: String, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_PREFIX + appId, on).apply()
    }

    /** WebView'a enjekte edilecek JS sarmalayıcı: `window.minis.call(...)`. */
    const val JS_SHIM: String = """
        (function () {
          if (window.minis) return;
          function raw(method, args) {
            if (!window.__minis__) return { ok: false, error: 'bridge yok' };
            try { return JSON.parse(window.__minis__.call(method, JSON.stringify(args || {}))); }
            catch (e) { return { ok: false, error: String(e) }; }
          }
          window.minis = {
            call: raw,
            info: function () { return raw('info', {}); },
            storage: {
              get: function (k) { return raw('storage.get', { key: k }); },
              set: function (k, v) { return raw('storage.set', { key: k, value: v }); }
            },
            files: {
              list: function () { return raw('files.list', {}); },
              read: function (p) { return raw('files.read', { path: p }); },
              write: function (p, body) { return raw('files.write', { path: p, body: body }); },
              remove: function (p) { return raw('files.delete', { path: p }); }
            }
          };
        })();
    """.trimIndent()

    // ---- dağıtıcı (saf; Android yalnız Context + dosya sistemi) ----

    /** Gelen çağrıyı yöntem kurallarına göre yürütür; her zaman JSON metni döner. */
    fun dispatch(context: Context, appId: String, method: String, argsJson: String): String {
        val m = method.trim()
        if (m !in METHODS) return error("bilinmeyen yöntem: $m")
        val args = runCatching { JSONObject(argsJson.ifBlank { "{}" }) }.getOrElse { JSONObject() }
        return runCatching {
            when (m) {
                "info" -> ok(
                    JSONObject()
                        .put("id", appId)
                        .put("name", MiniAppStore.find(context, appId)?.name ?: appId)
                        .put("version", 1),
                )
                "storage.get" -> {
                    val key = args.optString("key", "").trim()
                    if (key.isEmpty()) error("key gerekli")
                    else ok(JSONObject().put("value", kvMap(context, appId)[key] ?: JSONObject.NULL))
                }
                "storage.set" -> {
                    val key = args.optString("key", "").trim()
                    if (key.isEmpty()) error("key gerekli")
                    else {
                        val map = kvMap(context, appId).toMutableMap()
                        map[key] = args.optString("value", "")
                        saveKv(context, appId, map)
                        ok(JSONObject().put("saved", key))
                    }
                }
                "files.list" -> {
                    val arr = JSONArray()
                    MiniAppStorage.list(context, appId).forEach { arr.put(it) }
                    ok(JSONObject().put("files", arr))
                }
                "files.read" -> {
                    val path = args.optString("path", "").trim()
                    val body = MiniAppStorage.read(context, appId, path)
                    when {
                        body == null -> error("dosya yok: $path")
                        body.length > MAX_READ_CHARS -> error("dosya çok büyük (en fazla $MAX_READ_CHARS karakter)")
                        else -> ok(JSONObject().put("body", body))
                    }
                }
                "files.write" -> {
                    val path = args.optString("path", "").trim()
                    val body = args.optString("body", "")
                    when {
                        path.isEmpty() -> error("path gerekli")
                        body.length > MAX_WRITE_CHARS -> error("içerik çok büyük (en fazla $MAX_WRITE_CHARS karakter)")
                        MiniAppStorage.write(context, appId, path, body) == null -> error("yol geçersiz: $path")
                        else -> ok(JSONObject().put("written", path))
                    }
                }
                "files.delete" -> {
                    val path = args.optString("path", "").trim()
                    if (path.isEmpty()) error("path gerekli")
                    else ok(JSONObject().put("deleted", MiniAppStorage.delete(context, appId, path)))
                }
                else -> error("bilinmeyen yöntem: $m")
            }
        }.getOrElse { error(it.message ?: "hata") }
    }

    private fun kvMap(context: Context, appId: String): Map<String, String> = runCatching {
        val raw = MiniAppStorage.read(context, appId, KV_FILE) ?: return emptyMap()
        val o = JSONObject(raw)
        val out = LinkedHashMap<String, String>()
        o.keys().forEach { k -> out[k] = o.optString(k, "") }
        out
    }.getOrDefault(emptyMap())

    private fun saveKv(context: Context, appId: String, map: Map<String, String>) {
        val o = JSONObject()
        map.forEach { (k, v) -> o.put(k, v) }
        MiniAppStorage.write(context, appId, KV_FILE, o.toString())
    }

    private fun ok(data: JSONObject): String =
        JSONObject().put("ok", true).put("data", data).toString()

    private fun error(msg: String): String =
        JSONObject().put("ok", false).put("error", msg).toString()
}

/**
 * WebView'a `addJavascriptInterface` ile bağlanan nesne. Tüm çağrılar
 * [MiniAppBridge.dispatch] üzerinden geçer (tek karar noktası).
 */
class MiniAppJsBridge(private val context: Context, private val appId: String) {
    @JavascriptInterface
    fun call(method: String, argsJson: String): String =
        MiniAppBridge.dispatch(context, appId, method, argsJson)
}
