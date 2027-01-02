package com.openminis.app.miniapp.platform

import com.openminis.app.miniapp.MiniAppStorage

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** [T-miniapp-platform] Uygulama başına son layout (Compose renderer bunu izler). */
object MiniAppLayoutStore {
    private val _layouts = MutableStateFlow<Map<String, JSONObject>>(emptyMap())
    val layouts: StateFlow<Map<String, JSONObject>> = _layouts.asStateFlow()

    fun set(appId: String, layout: JSONObject) {
        _layouts.value = _layouts.value + (appId to layout)
    }

    fun get(appId: String): JSONObject? = _layouts.value[appId]

    fun clear(appId: String) {
        _layouts.value = _layouts.value - appId
    }

    fun resetForTest() {
        _layouts.value = emptyMap()
    }
}

/** [T-miniapp-platform] Ana ekran widget'ına MiniApp'in yazdığı son metin. */
object MiniAppWidgetStore {
    private const val PREFS = "miniapp_widgets"

    fun set(context: Context, appId: String, title: String, text: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(appId, JSONObject().put("title", title.ifBlank { appId }).put("text", text).toString())
            .putString("__latest", appId)
            .apply()
        runCatching { com.openminis.app.widget.MiniappWidgetProvider.refresh(context) }
    }

    fun get(context: Context, appId: String): JSONObject? = runCatching {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(appId, null) ?: return null
        JSONObject(raw)
    }.getOrNull()
}

/**
 * [T-miniapp-platform] Köprü v2 — tek karar noktası.
 *
 * Akış: yöntem katalogda mı → izin onaylı mı → çalıştır → denetim + metrik.
 * İzin reddi anlamlı bir hata döner ve [MiniAppAudit] günlüğüne yazılır.
 * Eski [MiniAppBridge] yöntemleri (`minis.storage.*`, `files.list`…) burada
 * da geçerlidir (geriye dönük uyum).
 */
object MiniAppBridgeV2 {

    /** Parça okuma/yazma tavanı (tek çağrı) — dosya kotası ayrıca denetlenir. */
    private const val MAX_CHUNK = 512 * 1024


    fun dispatch(context: Context, appId: String, method: String, argsJson: String): String {
        val args = runCatching { JSONObject(argsJson.ifBlank { "{}" }) }.getOrElse { JSONObject() }
        val argMap = HashMap<String, Any?>()
        args.keys().forEach { argMap[it] = args.opt(it) }
        val api = MiniAppApiCatalog.find(method)
            ?: return error("bilinmeyen yöntem: $method")
        val perm = MiniAppApiCatalog.permissionFor(method, argMap)
        try {
            if (perm.isNotEmpty()) MiniAppPermissionStore.require(context, appId, perm)
        } catch (e: PermissionDenied) {
            MiniAppAudit.onCall(context, appId, method, denied = true)
            return error(e.message ?: "izin reddedildi")
        }
        MiniAppAudit.onCall(context, appId, method)
        return try {
            when (method) {
                "info" -> {
                    val m = MiniAppPlatformStore.manifest(context, appId)
                    // v1 mağaza kaydı (MiniAppStore) v2 kaydı yoksa ad/kimlik bilgisini verir.
                    val legacyName = if (m == null) runCatching {
                        com.openminis.app.miniapp.MiniAppStore.find(context, appId)?.name
                    }.getOrNull() else null
                    ok(JSONObject()
                        .put("id", appId).put("name", m?.name ?: legacyName ?: appId)
                        .put("version", m?.version ?: "0.0.0").put("ui", m?.ui ?: MiniAppManifest.UI_LAYOUT)
                        .put("permissions", JSONArray(m?.permissions ?: emptyList<String>()))
                        .put("quota", (m?.quota ?: MiniAppQuota()).toJson()))
                }
                "permissions.granted" ->
                    ok(JSONObject().put("granted", JSONArray(MiniAppPermissionStore.granted(context, appId).toList())))
                "permissions.has" -> {
                    val key = args.optString("key")
                    ok(JSONObject().put("key", key).put("granted", MiniAppPermissionStore.isGranted(context, appId, key)))
                }

                // ---- tema ----
                "ui.theme" -> {
                    val dark = (context.resources.configuration.uiMode and
                        android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                        android.content.res.Configuration.UI_MODE_NIGHT_YES
                    ok(JSONObject()
                        .put("mode", if (dark) "dark" else "light")
                        .put("colors", JSONObject()
                            .put("background", if (dark) "#121318" else "#FDFBFF")
                            .put("surface", if (dark) "#1D1F25" else "#FFFFFF")
                            .put("surfaceVariant", if (dark) "#2A2D35" else "#E7E0EC")
                            .put("primary", "#4F7CFF")
                            .put("onBackground", if (dark) "#E6E1E5" else "#1B1B1F")
                            .put("onSurfaceVariant", if (dark) "#CAC4D0" else "#49454F")
                            .put("danger", "#B3261E")
                            .put("success", "#2E7D32")
                            .put("warn", "#B26A00"))
                        .put("radius", JSONObject().put("sm", 8).put("md", 12).put("lg", 16).put("pill", 999))
                        .put("spacing", JSONObject().put("xs", 4).put("sm", 8).put("md", 12).put("lg", 16).put("xl", 24))
                        .put("typography", JSONObject().put("title", 22).put("subtitle", 16).put("body", 15).put("small", 12)))
                }

                // ---- zamanlayıcılar ----
                "timer.after" -> {
                    val id = args.optString("id", "t" + (System.currentTimeMillis() % 100000))
                    MiniAppTimerScheduler.after(context, appId, id, args.optLong("ms", 1000))
                    ok(JSONObject().put("scheduled", id).put("ms", args.optLong("ms", 1000).coerceAtLeast(250)))
                }
                "timer.every" -> {
                    val id = args.optString("id", "i" + (System.currentTimeMillis() % 100000))
                    MiniAppTimerScheduler.every(context, appId, id, args.optLong("ms", 60_000))
                    ok(JSONObject().put("scheduled", id).put("ms", args.optLong("ms", 60_000).coerceAtLeast(5000)))
                }
                "timer.cancel" -> {
                    val id = args.optString("id")
                    ok(JSONObject().put("cancelled", MiniAppTimerScheduler.cancel(context, appId, id)))
                }
                "timer.list" -> ok(JSONObject().put("timers", JSONArray(MiniAppTimerScheduler.list(appId))))

                // ---- depolama ----
                "storage.get" -> {
                    val k = args.optString("key")
                    val kv = readKv(context, appId)
                    val v = kv.opt(k)
                    ok(JSONObject().put("value", if (v == JSONObject.NULL || v == null) JSONObject.NULL else v))
                }
                "storage.set" -> {
                    val k = args.optString("key")
                    if (k.isBlank() || k.length > 120) throw IllegalArgumentException("key gerekli (<=120)")
                    val v = args.opt("value")
                    val raw = if (v is String) v else JSONObject.wrap(v)?.toString() ?: "null"
                    val q = MiniAppQuota.of(context, appId)
                    if (raw.length > q.storageKB * 1024) throw IllegalArgumentException("değer çok büyük (kota: ${q.storageKB}KB — manifest quota.storageKB)")
                    val kv = readKv(context, appId)
                    if (!kv.has(k) && kv.length() >= q.keys) throw IllegalArgumentException("anahtar sınırı aşıldı (${q.keys} — manifest quota.keys)")
                    kv.put(k, raw)
                    if (kv.toString().length > q.storageKB * 1024) throw IllegalArgumentException("depolama kotası aşıldı (${q.storageKB}KB)")
                    writeKv(context, appId, kv)
                    ok(JSONObject().put("saved", k))
                }
                "storage.remove" -> {
                    val kv = readKv(context, appId); val k = args.optString("key")
                    val had = kv.has(k); kv.remove(k); writeKv(context, appId, kv)
                    ok(JSONObject().put("removed", had))
                }
                "storage.keys" -> {
                    val kv = readKv(context, appId); val a = JSONArray()
                    kv.keys().forEach { a.put(it) }
                    ok(JSONObject().put("keys", a))
                }
                "storage.clear" -> { writeKv(context, appId, JSONObject()); ok(JSONObject().put("cleared", true)) }

                // ---- dosyalar ----
                "files.list" -> {
                    val dir = args.optString("dir", "").trim()
                    var files = MiniAppStorage.list(context, appId)
                    if (dir.isNotEmpty()) files = files.filter { it.startsWith(dir.trimEnd('/') + "/") }
                    ok(JSONObject().put("files", JSONArray(files)))
                }
                "files.read" -> {
                    val path = args.optString("path").trim()
                    val body = MiniAppStorage.read(context, appId, path) ?: throw IllegalArgumentException("dosya yok: $path")
                    val q = MiniAppQuota.of(context, appId)
                    if (body.length > q.fileKB * 1024) throw IllegalArgumentException("dosya çok büyük (kota: ${q.fileKB}KB — files.readChunk kullanın)")
                    ok(JSONObject().put("body", body))
                }
                "files.write" -> {
                    val path = args.optString("path").trim()
                    val body = args.optString("body")
                    if (path.isEmpty()) throw IllegalArgumentException("path gerekli")
                    val q = MiniAppQuota.of(context, appId)
                    if (body.length > q.fileKB * 1024) throw IllegalArgumentException("içerik çok büyük (kota: ${q.fileKB}KB — files.append kullanın)")
                    MiniAppStorage.write(context, appId, path, body) ?: throw IllegalArgumentException("yol geçersiz: $path")
                    checkTotalQuota(context, appId, q, path)
                    ok(JSONObject().put("written", path))
                }
                "files.append" -> {
                    val path = args.optString("path").trim()
                    val chunk = args.optString("chunk").ifEmpty { args.optString("body") }
                    if (path.isEmpty()) throw IllegalArgumentException("path gerekli")
                    if (chunk.isEmpty()) throw IllegalArgumentException("chunk gerekli")
                    val f = safeFile(context, appId, path) ?: throw IllegalArgumentException("yol geçersiz: $path")
                    f.parentFile?.mkdirs()
                    val q = MiniAppQuota.of(context, appId)
                    if (f.length() + chunk.length > q.fileKB * 1024) throw IllegalArgumentException("dosya kotası aşılacak (${q.fileKB}KB)")
                    f.appendText(chunk)
                    checkTotalQuota(context, appId, q, path)
                    ok(JSONObject().put("appended", chunk.length).put("size", f.length()))
                }
                "files.readChunk" -> {
                    val path = args.optString("path").trim()
                    val f = safeFile(context, appId, path) ?: throw IllegalArgumentException("yol geçersiz: $path")
                    if (!f.isFile) throw IllegalArgumentException("dosya yok: $path")
                    val q = MiniAppQuota.of(context, appId)
                    val size = args.optInt("size", 64 * 1024).coerceIn(1, minOf(MAX_CHUNK, q.fileKB * 1024))
                    val offset = args.optLong("offset", 0L).coerceAtLeast(0L).coerceAtMost(f.length())
                    val total = f.length()
                    val len = minOf(size.toLong(), total - offset).toInt()
                    val buf = ByteArray(len)
                    java.io.RandomAccessFile(f, "r").use { raf ->
                        raf.seek(offset)
                        var read = 0
                        while (read < len) {
                            val n = raf.read(buf, read, len - read)
                            if (n <= 0) break
                            read += n
                        }
                    }
                    val next = offset + len
                    ok(JSONObject().put("chunk", String(buf, Charsets.UTF_8))
                        .put("offset", offset).put("nextOffset", next).put("totalBytes", total)
                        .put("eof", next >= total))
                }
                "files.size" -> {
                    val path = args.optString("path").trim()
                    val f = safeFile(context, appId, path) ?: throw IllegalArgumentException("yol geçersiz: $path")
                    ok(JSONObject().put("exists", f.isFile).put("bytes", if (f.isFile) f.length() else 0L))
                }
                "files.delete" -> ok(JSONObject().put("deleted", MiniAppStorage.delete(context, appId, args.optString("path").trim())))
                "files.exists" -> ok(JSONObject().put("exists", fileExists(context, appId, args.optString("path").trim())))
                "files.mkdir" -> {
                    val rel = args.optString("path").trim()
                    if (rel.isEmpty() || rel.contains("..") || rel.startsWith("/")) throw IllegalArgumentException("yol geçersiz")
                    File(MiniAppStorage.ensure(context, appId), rel).mkdirs()
                    ok(JSONObject().put("created", rel))
                }
                "files.info" -> {
                    val rel = args.optString("path").trim()
                    val f = safeFile(context, appId, rel) ?: throw IllegalArgumentException("yol geçersiz")
                    ok(JSONObject().put("exists", f.exists()).put("size", if (f.isFile) f.length() else 0L))
                }

                // ---- ağ ----
                "net.fetch" -> return MiniAppNet.fetch(context, appId, args)
                "net.abort" -> {
                    val id = args.optString("id").trim()
                    if (id.isEmpty()) throw IllegalArgumentException("id gerekli")
                    ok(JSONObject().put("aborted", MiniAppNet.abort(context, appId, id)))
                }

                // ---- cihaz ----
                "device.call" -> deviceCall(context, appId, args)

                // ---- arayüz ----
                "ui.setLayout" -> {
                    val raw = args.opt("layout")?.let { if (it is JSONObject) it.toString() else it.toString() } ?: "{}"
                    val (o, err) = MiniAppLayout.parse(raw)
                    if (o == null) throw IllegalArgumentException(err ?: "geçersiz layout")
                    MiniAppLayoutStore.set(appId, o)
                    ok(JSONObject().put("applied", true))
                }
                "ui.getLayout" -> ok(JSONObject().put("layout", MiniAppLayoutStore.get(appId) ?: JSONObject()))
                "ui.patch" -> {
                    val id = "mp-" + appId.take(12) + "-" + (System.currentTimeMillis() % 100000)
                    val patch = com.openminis.app.uipatch.UiPatch(
                        id = id,
                        screen = args.optString("screen", "chat"),
                        kind = args.optString("kind", "chip"),
                        label = args.optString("label", appId),
                        icon = args.optString("icon", "spark"),
                        action = args.optString("action", "prompt"),
                        value = args.optString("value", ""),
                        body = args.optString("body", ""),
                        color = args.optString("color", "default"),
                    )
                    if (!patch.isValid()) throw IllegalArgumentException("patch geçersiz")
                    com.openminis.app.uipatch.UiPatchStore.ensureLoaded(context)
                    com.openminis.app.uipatch.UiPatchStore.add(context, patch)
                    ok(JSONObject().put("id", id))
                }
                "ui.unpatch" -> {
                    com.openminis.app.uipatch.UiPatchStore.ensureLoaded(context)
                    com.openminis.app.uipatch.UiPatchStore.remove(context, args.optString("id"))
                    ok(JSONObject().put("removed", true))
                }
                "ui.toast" -> {
                    val text = args.optString("text")
                    MiniAppUi.toast(context, text)
                    ok(JSONObject().put("shown", true))
                }

                // ---- olaylar / bus ----
                "events.on" -> {
                    val t = args.optString("topic")
                    if (t.isBlank()) throw IllegalArgumentException("topic gerekli")
                    MiniAppEventBus.subscribe(appId, t)
                    ok(JSONObject().put("subscribed", t))
                }
                "events.off" -> {
                    val t = args.optString("topic").ifBlank { null }
                    MiniAppEventBus.unsubscribe(appId, t)
                    ok(JSONObject().put("unsubscribed", t ?: "*"))
                }
                "events.poll" -> {
                    val a = JSONArray()
                    MiniAppEventBus.poll(appId).forEach { a.put(it) }
                    ok(JSONObject().put("events", a))
                }
                "bus.publish" -> {
                    val topic = args.optString("topic").ifBlank { "message" }
                    val to = args.optString("to").ifBlank { null }
                    val payload = args.opt("payload")?.toString() ?: ""
                    MiniAppEventBus.publish(context, appId, topic, payload, to)
                    ok(JSONObject().put("sent", true).put("topic", topic))
                }

                // ---- bildirim / widget ----
                "notify.send" -> {
                    val nid = args.optInt("id", 1)
                    MiniAppUi.notify(context, appId, nid, args.optString("title", appId), args.optString("body", ""))
                    ok(JSONObject().put("sent", true))
                }
                "widget.set" -> {
                    MiniAppWidgetStore.set(context, appId, args.optString("title", appId), args.optString("text", ""))
                    ok(JSONObject().put("updated", true))
                }

                // ---- yönetim ----
                "i18n.t" -> {
                    val key = args.optString("key")
                    ok(JSONObject().put("text", MiniAppI18n.translate(context, appId, key, args.optString("fallback").ifBlank { null }))
                        .put("lang", MiniAppI18n.deviceLang()))
                }
                "background.start" -> {
                    val mins = args.optInt("minutes", 15).coerceIn(15, 1440)
                    MiniAppBackgroundScheduler.start(context, appId, mins)
                    ok(JSONObject().put("started", mins))
                }
                "background.stop" -> { MiniAppBackgroundScheduler.stop(context, appId); ok(JSONObject().put("stopped", true)) }
                "log" -> {
                    val lvl = args.optString("level", "info")
                    val msg = args.optString("message").take(500)
                    MiniAppAudit.record(context, appId, "log.$lvl", msg)
                    ok(JSONObject().put("logged", true))
                }
                "state.save" -> {
                    val state = args.opt("state")?.toString() ?: "{}"
                    MiniAppStorage.write(context, appId, STATE_FILE, state)
                    ok(JSONObject().put("saved", true))
                }
                "state.load" -> {
                    val raw = MiniAppStorage.read(context, appId, STATE_FILE)
                    ok(JSONObject().put("state", if (raw == null) JSONObject.NULL else JSONObject(raw)))
                }
                "crash.report" -> {
                    MiniAppAudit.onCrash(context, appId, args.optString("message", "bilinmeyen"))
                    ok(JSONObject().put("reported", true))
                }

                // ---- v2 (atolye/02-sozlesme/01-api-v2.md) ----
                "app.version" -> {
                    val m = MiniAppPlatformStore.manifest(context, appId)
                    ok(JSONObject()
                        .put("version", m?.version ?: "0.0.0")
                        .put("versionCode", m?.versionCode ?: 0)
                        .put("apiVersion", MiniAppLimits.API_VERSION))
                }
                "app.settings.get" -> {
                    val m = MiniAppPlatformStore.manifest(context, appId)
                    val key = args.optString("key").trim()
                    val all = MiniAppSettings.effective(context, appId, m)
                    if (key.isEmpty()) ok(JSONObject().put("values", all))
                    else ok(JSONObject().put("value", if (all.has(key)) all.opt(key) else JSONObject.NULL))
                }
                "app.settings.set" -> {
                    val m = MiniAppPlatformStore.manifest(context, appId)
                    val key = args.optString("key").trim()
                    val err = MiniAppSettings.set(context, appId, m, key, args.opt("value"))
                    if (err != null) error(err) else ok(JSONObject().put("saved", key))
                }
                "app.share" -> {
                    val text = args.optString("text").take(4000)
                    if (text.isEmpty()) error("text gerekli") else {
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_TEXT, text)
                            args.optString("title").takeIf { it.isNotBlank() }
                                ?.let { putExtra(android.content.Intent.EXTRA_SUBJECT, it) }
                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching { context.startActivity(android.content.Intent.createChooser(send, null)) }
                        ok(JSONObject().put("shared", true))
                    }
                }
                "files.append" -> {
                    val path = args.optString("path").trim()
                    val body = args.optString("body")
                    val cur = MiniAppStorage.read(context, appId, path) ?: ""
                    if (cur.length + body.length > MiniAppLimits.WRITE_BYTES) throw IllegalArgumentException("dosya çok büyük")
                    MiniAppStorage.write(context, appId, path, cur + body)
                        ?: throw IllegalArgumentException("yol geçersiz: $path")
                    ok(JSONObject().put("written", path))
                }
                "files.move" -> {
                    val from = args.optString("from").trim()
                    val to = args.optString("to").trim()
                    val src = safeFile(context, appId, from) ?: throw IllegalArgumentException("yol geçersiz: $from")
                    val dst = safeFile(context, appId, to) ?: throw IllegalArgumentException("yol geçersiz: $to")
                    if (!src.isFile) throw IllegalArgumentException("dosya yok: $from")
                    dst.parentFile?.mkdirs()
                    if (dst.exists()) dst.delete()
                    ok(JSONObject().put("moved", src.renameTo(dst)))
                }
                "files.stat" -> {
                    val rel = args.optString("path").trim()
                    val f = safeFile(context, appId, rel) ?: throw IllegalArgumentException("yol geçersiz")
                    ok(JSONObject().put("exists", f.exists())
                        .put("size", if (f.isFile) f.length() else 0L)
                        .put("mtime", if (f.exists()) f.lastModified() else 0L))
                }
                "cache.get" -> {
                    val key = args.optString("key").trim()
                    if (key.isEmpty()) error("key gerekli") else {
                        val c = readCache(context, appId)
                        ok(JSONObject().put("value", if (c.has(key)) c.opt(key) else JSONObject.NULL))
                    }
                }
                "cache.set" -> {
                    val key = args.optString("key").trim()
                    val value = args.optString("value")
                    if (key.isEmpty()) error("key gerekli") else {
                        val c = readCache(context, appId)
                        c.put(key, value)
                        writeCacheBounded(context, appId, c)
                        ok(JSONObject().put("saved", key))
                    }
                }
                "cache.clear" -> {
                    MiniAppStorage.delete(context, appId, CACHE_FILE)
                    ok(JSONObject().put("cleared", true))
                }
                "timer.cancelAll" -> {
                    MiniAppTimerScheduler.cancelApp(appId)
                    ok(JSONObject().put("cancelled", true))
                }
                "events.once" -> {
                    val t = args.optString("topic").trim()
                    if (t.isEmpty()) error("topic gerekli") else {
                        MiniAppEventBus.subscribeOnce(appId, t)
                        ok(JSONObject().put("subscribed", t))
                    }
                }
                "power.wakeLock" -> {
                    val secs = args.optInt("seconds", 30).coerceIn(1, 60)
                    val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                    val lock = pm?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "miniapp:$appId")
                    runCatching {
                        lock?.acquire(secs * 1000L)
                        lock?.release()
                    }
                    ok(JSONObject().put("held", secs))
                }
                else -> error("bilinmeyen yöntem: $method")
            }
        } catch (e: Exception) {
            error(e.message ?: "hata")
        }
    }

    // ---- yardımcılar ----

    private const val KV_FILE = "data/.minis-kv.json"
    private const val LEGACY_KV_FILE = "data/kv.json"
    private const val STATE_FILE = "data/.minis-state.json"
    private const val CACHE_FILE = "data/.minis-cache.json"

    private fun readCache(context: Context, appId: String): JSONObject =
        runCatching { JSONObject(MiniAppStorage.read(context, appId, CACHE_FILE) ?: "{}") }
            .getOrDefault(JSONObject())

    /** [T-miniapp-v2-cache] LRU benzeri kırpma: toplam değer boyutu 1 MB'ı aşarsa
     * en eski eklenen anahtarlar düşer (JSONObject anahtar sırası korunur). */
    private fun writeCacheBounded(context: Context, appId: String, cache: JSONObject) {
        var total = cache.toString().length
        if (total > MiniAppLimits.CACHE_BYTES) {
            val keys = cache.keys()
            val ordered = ArrayList<String>()
            while (keys.hasNext()) ordered += keys.next()
            for (k in ordered) {
                if (total <= MiniAppLimits.CACHE_BYTES) break
                total -= (cache.optString(k).length + k.length + 6)
                cache.remove(k)
            }
        }
        MiniAppStorage.write(context, appId, CACHE_FILE, cache.toString())
    }

    private fun readKv(context: Context, appId: String): JSONObject {
        val raw = MiniAppStorage.read(context, appId, KV_FILE)
        if (raw != null) return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
        // [T-miniapp-v1-bridge-delegate] Legacy v1 apps kept their KV in
        // data/kv.json; import once so their saved settings survive the move
        // to the v2 store (the old file is left in place as a backup).
        val legacy = MiniAppStorage.read(context, appId, LEGACY_KV_FILE) ?: return JSONObject()
        val imported = runCatching { JSONObject(legacy) }.getOrDefault(JSONObject())
        if (imported.length() > 0) writeKv(context, appId, imported)
        return imported
    }

    private fun writeKv(context: Context, appId: String, kv: JSONObject) {
        MiniAppStorage.write(context, appId, KV_FILE, kv.toString())
    }

    private fun safeFile(context: Context, appId: String, rel: String): File? {
        if (rel.isEmpty() || rel.startsWith("/") || rel.contains("..")) return null
        val root = MiniAppStorage.ensure(context, appId).canonicalFile
        val f = File(root, rel)
        return if (f.canonicalPath.startsWith(root.path + File.separator)) f else null
    }

    /** Uygulama klasörünün tümü (veri + varlık) toplam kotayı aştıysa son yazılanı geri alır. */
    private fun checkTotalQuota(context: Context, appId: String, q: MiniAppQuota, path: String) {
        val st = MiniAppStorage.stats(context, appId)
        if (st.bytes <= q.totalBytes) return
        // Bu çağrıda yazılan dosyayı sil (kota aşımını büyütme) ve anlamlı hata dön.
        runCatching { safeFile(context, appId, path)?.delete() }
        throw IllegalArgumentException("toplam depolama kotası aşıldı (${q.totalKB}KB — manifest quota.totalKB)")
    }

    private fun fileExists(context: Context, appId: String, rel: String): Boolean =
        safeFile(context, appId, rel)?.exists() == true

    private fun deviceCall(context: Context, appId: String, args: JSONObject): String {
        val op = args.optString("op").trim()
        val data: JSONObject = when (op) {
            "info" -> JSONObject()
                .put("model", Build.MODEL).put("manufacturer", Build.MANUFACTURER)
                .put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT)
            "battery" -> {
                val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
                val intent = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                JSONObject().put("level", level).put("charging",
                    status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
            }
            "network" -> {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                @Suppress("DEPRECATION")
                val ni = cm?.activeNetworkInfo
                JSONObject().put("connected", ni?.isConnected ?: false)
                    .put("type", ni?.typeName ?: "none")
            }
            "clipboard.get" -> {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                JSONObject().put("text", cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() ?: "")
            }
            "clipboard.set" -> {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("miniapp", args.optString("text", "")))
                JSONObject().put("set", true)
            }
            "notification" -> {
                MiniAppUi.notify(context, appId, args.optInt("id", 7),
                    args.optString("title", appId), args.optString("body", ""))
                JSONObject().put("sent", true)
            }
            "vibrate" -> {
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                val ms = args.optLong("ms", 100).coerceIn(10, 1000)
                if (Build.VERSION.SDK_INT >= 26) v?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
                else @Suppress("DEPRECATION") v?.vibrate(ms)
                JSONObject().put("vibrated", ms)
            }
            // [T-ecosystem-call] 01.1: uygulamalar arası çağrı — izin/döngü/derinlik denetimli.
            "apps.call" -> {
                val exportId = args.optString("export").trim()
                if (exportId.isEmpty()) throw IllegalArgumentException("export alanı zorunlu")
                // [FIX-export-toggle] Global ekosistem anahtarı: kapalıysa hiçbir uygulamalar arası çağrı yapılmaz.
                if (!MiniAppPlatformStore.isEcosystemCallEnabled(context)) {
                    throw IllegalStateException("E_ECOSYSTEM_OFF: uygulamalar arası çağrı kapalı (Ayarlar > Uygulamalar)")
                }
                MiniAppPlatformStore.ensureLoaded(context)
                val apps = MiniAppPlatformStore.apps.value
                val stack = args.optJSONArray("stack")?.let { a -> (0 until a.length()).map { a.optString(it) } }
                    ?: emptyList()
                val depth = args.optInt("depth", 0)
                // İzin denetimi: hedef sağlayıcının onaylı izinleri bağlamında.
                val provider = apps.firstOrNull { r -> r.manifest.ecoExports.any { it.id == exportId } }
                val granted = provider?.let { MiniAppPermissionStore.granted(context, it.manifest.id) } ?: emptySet()
                if (stack.contains(exportId)) throw IllegalStateException("E_CYCLE: döngüsel çağrı: $exportId")
                if (depth >= MiniAppCallGuard.MAX_DEPTH) throw IllegalStateException("E_DEPTH: çağrı derinliği aşıldı")
                val (decision, export) = MiniAppCallGuard.decide(appId, exportId, apps, granted, stack, depth)
                when (decision) {
                    CallDecision.OK -> {
                        if (export == null) throw IllegalStateException("E_NOT_FOUND: $exportId")
                        JSONObject().put("export", exportId).put("title", export.title)
                            .put("async", export.async).put("provider", provider?.manifest?.id ?: "")
                    }
                    CallDecision.PERMISSION -> throw IllegalStateException("E_PERMISSION: izin yok: ${export?.permission}")
                    CallDecision.SELF -> throw IllegalStateException("E_SELF: uygulama kendini çağıramaz")
                    CallDecision.SUSPENDED -> throw IllegalStateException("E_SUSPENDED: sağlayıcı askıda")
                    CallDecision.CYCLE -> throw IllegalStateException("E_CYCLE: döngüsel çağrı")
                    CallDecision.DEPTH -> throw IllegalStateException("E_DEPTH: çağrı derinliği aşıldı")
                    CallDecision.NOT_FOUND -> throw IllegalStateException("E_NOT_FOUND: dışa açım yok: $exportId")
                    // [FIX-export-toggle] export manifestte kapalı ya da kullanıcı override'ı false
                    CallDecision.DISABLED -> throw IllegalStateException("E_DISABLED: dışa açım kapalı: $exportId")
                }
            }
            "alarm" -> {
                val ms = args.optLong("delayMs", 0).coerceIn(1000, 24 * 3600 * 1000L)
                MiniAppAlarmScheduler.schedule(context, appId, args.optString("label", appId), ms)
                JSONObject().put("scheduled", ms)
            }
            "location" -> {
                val lm = context.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
                @Suppress("MissingPermission")
                val last = runCatching { lm?.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER) }.getOrNull()
                    ?: runCatching { lm?.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER) }.getOrNull()
                if (last == null) throw IllegalStateException("konum yok (izin veya GPS kapalı)")
                JSONObject().put("lat", last.latitude).put("lon", last.longitude)
                    .put("accuracy", last.accuracy).put("ts", last.time)
            }
            "wifi", "bluetooth", "nfc", "sound", "speak", "camera", "camera.torch", "contacts", "calendar",
            "record.start", "record.stop", "audio.play", "audio.stop", "photos" ->
                MiniAppDeviceOps.call(context, appId, op, args)
            else -> throw IllegalArgumentException("bilinmeyen cihaz işlemi: $op")
        }
        return ok(data)
    }

    private fun ok(data: JSONObject): String = JSONObject().put("ok", true).put("data", data).toString()
    private fun error(msg: String): String = JSONObject().put("ok", false).put("error", msg).toString()
}

/** Toast/bildirim sarmalayıcı — Android nesnelerini köprüden ayırır. */
internal object MiniAppUi {
    fun toast(context: Context, text: String) {
        android.os.Handler(context.mainLooper).post {
            android.widget.Toast.makeText(context.applicationContext, text.take(200), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun notify(context: Context, appId: String, id: Int, title: String, body: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = "miniapp_$appId"
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(channel, "MiniApp: $appId", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val builder = if (Build.VERSION.SDK_INT >= 26)
            android.app.Notification.Builder(context.applicationContext, channel)
        else @Suppress("DEPRECATION") android.app.Notification.Builder(context.applicationContext)
        val n = builder.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title.take(80)).setContentText(body.take(200)).build()
        runCatching { nm.notify(appId.hashCode() + id, n) }
    }
}
