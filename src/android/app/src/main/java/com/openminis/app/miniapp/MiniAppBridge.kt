package com.openminis.app.miniapp

import android.content.Context
import android.webkit.JavascriptInterface
import com.openminis.app.miniapp.platform.MiniAppBridgeV2
import com.openminis.app.miniapp.platform.MiniAppPermissionStore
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

    /** İzin verilen yöntem adları — tek kaynak (doküman + test + dağıtıcı). */
    val METHODS: Set<String> = setOf(
        "info",
        "storage.get", "storage.set",
        "files.list", "files.read", "files.write", "files.delete",
    )

    /** v1 veri yüzeyinin izin kümesi: köprü açılınca kullanıcı onayı sayılır. */
    private val V1_SCOPE: List<String> = listOf("storage", "files.read", "files.write")

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context, appId: String): Boolean =
        prefs(context).getBoolean(KEY_PREFIX + appId, false)

    fun setEnabled(context: Context, appId: String, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_PREFIX + appId, on).apply()
        // [T-miniapp-v1-bridge-delegate] The v1 data surface is exactly the
        // storage + files scope. Enabling the legacy bridge IS the user's
        // consent for those three permissions; without them the delegated v2
        // dispatcher would (correctly) deny every call.
        if (on) {
            MiniAppPermissionStore.grant(context, appId, V1_SCOPE)
        } else {
            for (k in V1_SCOPE) MiniAppPermissionStore.revoke(context, appId, k)
        }
    }

    /** WebView'a enjekte edilecek JS sarmalayıcı: `window.minis.call(...)`. */
    val JS_SHIM: String = """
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

    /**
     * Gelen çağrıyı yöntem kurallarına göre yürütür; her zaman JSON metni döner.
     *
     * [T-miniapp-v1-bridge-delegate] v2'den itibaren tüm çağrılar
     * `MiniAppBridgeV2.dispatch`'e delege edilir: izin denetimi, kota ve
     * denetim tek kapıdan geçer. Köprü bayrağı kapalıysa hiçbir yöntem çalışmaz
     * (eski sürüm bayrağa bakmadan doğrudan depoya erişiyordu).
     */
    fun dispatch(context: Context, appId: String, method: String, argsJson: String): String {
        val m = method.trim()
        if (m !in METHODS) return error("bilinmeyen yöntem: $m")
        if (!enabled(context, appId)) return error("köprü kapalı: uygulama ayarlarından açın")
        return MiniAppBridgeV2.dispatch(context, appId, m, argsJson)
    }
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
