package com.openminis.app.miniapp.platform

/**
 * [T-miniapp-platform] API kataloğu — tek doğruluk kaynağı.
 *
 * Köprü ([MiniAppBridgeV2]) her çağrıda buradan yöntem + gerekli izni okur;
 * [markdown] aynı listeden otomatik API dokümanı üretir; ajan bu dokümanı
 * `miniapp` aracı `docs` eylemiyle okuyabilir.
 */
object MiniAppApiCatalog {

    data class Api(
        val method: String,
        val permission: String,
        val summary: String,
        val params: String = "",
        val returns: String = "",
    )

    val apis: List<Api> = listOf(
        Api("info", "", "Uygulama kimliği, adı, sürümü, izinleri", "", "{ id, name, version, ui }"),
        Api("permissions.granted", "", "Onaylı izinlerin listesi", "", "{ granted: [..] }"),
        Api("permissions.has", "", "Tek izin onaylı mı", "key", "{ granted }"),
        // depolama
        Api("storage.get", "storage", "Anahtar-değer okur", "key", "{ value }"),
        Api("storage.set", "storage", "Anahtar-değer yazar", "key, value", "{ saved }"),
        Api("storage.remove", "storage", "Anahtar siler", "key", "{ removed }"),
        Api("storage.keys", "storage", "Anahtarları listeler", "", "{ keys }"),
        Api("storage.clear", "storage", "Tüm anahtarları siler", "", "{ cleared }"),
        // dosyalar (yalnız kendi klasörü)
        Api("files.list", "files.read", "Kendi klasöründeki dosyaları listeler", "dir?", "{ files }"),
        Api("files.read", "files.read", "Dosya okur", "path", "{ body }"),
        Api("files.write", "files.write", "Dosya yazar", "path, body", "{ written }"),
        Api("files.delete", "files.write", "Dosya siler", "path", "{ deleted }"),
        Api("files.exists", "files.read", "Dosya var mı", "path", "{ exists }"),
        Api("files.mkdir", "files.write", "Klasör oluşturur", "path", "{ created }"),
        Api("files.info", "files.read", "Dosya boyutu/var mı", "path", "{ exists, size }"),
        // ağ
        Api("net.fetch", "net.http", "HTTPS isteği atar (zaman aşımı, iptal, host sınırı)", "url, method?, headers?, body?, timeoutMs?, id?", "{ status, body, headers }"),
        Api("net.abort", "net.http", "Uçuş halindeki isteği iptal eder", "id", "{ aborted }"),
        // cihaz
        Api("device.call", "device.*", "Cihaz aracı çağırır (op: info|battery|network|wifi|clipboard.get|clipboard.set|notification|vibrate|alarm|location|bluetooth|nfc|sound|speak|camera|camera.torch|contacts|calendar|record.start|record.stop|audio.play|audio.stop|photos)", "op, ...args", "{ ok, ... }"),
        Api("i18n.t", "", "Çoklu dil çevirisi", "key, fallback?", "{ text, lang }"),
        Api("background.start", "background", "Arka plan görevini başlatır (dakika)", "minutes", "{ started }"),
        Api("background.stop", "background", "Arka plan görevini durdurur", "", "{ stopped }"),
        // arayüz
        Api("ui.setLayout", "ui.layout", "JSON layout'u günceller (Compose arayüz)", "layout (nesne veya JSON)", "{ applied }"),
        Api("ui.getLayout", "ui.layout", "Son uygulanan layout'u döndürür", "", "{ layout }"),
        Api("ui.patch", "ui.patch", "UiPatch ekler (chip/banner/note/icon/divider)", "screen, kind, label, icon?, action?, value?, body?, color?", "{ id }"),
        Api("ui.unpatch", "ui.patch", "UiPatch siler", "id", "{ removed }"),
        Api("ui.toast", "", "Kısa mesaj gösterir", "text", "{ shown }"),
        Api("ui.theme", "", "Tema değişkenleri (mod, renkler, köşe, boşluk, tipografi)", "", "{ mode, colors, radius, spacing, typography }"),
        Api("timer.after", "", "Bir kez tetiklenecek zamanlayıcı (onTimer(id))", "id?, ms", "{ scheduled, ms }"),
        Api("timer.every", "", "Aralıklı zamanlayıcı (en az 5 sn)", "id?, ms", "{ scheduled, ms }"),
        Api("timer.cancel", "", "Zamanlayıcıyı iptal eder", "id", "{ cancelled }"),
        Api("timer.list", "", "Etkin zamanlayıcılar", "", "{ timers: [..] }"),
        // olaylar / veri yolu
        Api("events.on", "events", "Konuya abone olur", "topic", "{ subscribed }"),
        Api("events.off", "events", "Aboneliği bırakır", "topic?", "{ unsubscribed }"),
        Api("events.poll", "events", "Bekleyen olayları boşaltır", "", "{ events: [..] }"),
        Api("bus.publish", "bus", "Diğer MiniApp'lere/ajana yayın", "topic, payload, to?", "{ sent }"),
        // bildirim / widget
        Api("notify.send", "notify", "Bildirim gönderir", "id, title, body", "{ sent }"),
        Api("widget.set", "widget", "Ana ekran widget metnini günceller", "text, title?", "{ updated }"),
        // yönetim
        Api("log", "", "Günlüğe yazar", "level, message", "{ logged }"),
        Api("state.save", "storage", "Uygulama durumunu anlık görüntüler", "state (nesne)", "{ saved }"),
        Api("state.load", "storage", "Son anlık görüntüyü döndürür", "", "{ state }"),
        Api("crash.report", "", "Çökme/hata bildirir", "message", "{ reported }"),
        // ---- v2 (atolye/02-sozlesme/01-api-v2.md) ----
        Api("app.version", "", "Sürüm bilgisi", "", "{ version, versionCode, apiVersion }"),
        Api("app.settings.get", "config", "Ayar değeri (manifest settings şeması)", "key?", "{ values } veya { value }"),
        Api("app.settings.set", "config", "Ayar yazar (şema doğrulamalı)", "key, value", "{ saved } | INVALID_ARGS"),
        Api("app.share", "share", "Metni sistem paylaşım sayfasına gönderir", "text, title?", "{ shared }"),
        Api("files.append", "files.write", "Dosyanın sonuna ekler (parça)", "path, chunk|body", "{ written } "),
        Api("files.move", "files.write", "Kendi klasörü içinde taşır", "from, to", "{ moved }"),
        Api("files.stat", "files.read", "Dosya durumu", "path", "{ exists, size, mtime }"),
        Api("files.size", "files.read", "Dosyanın bayt boyutu", "path", "{ exists, bytes }"),
        Api("files.readChunk", "files.read", "Dosyadan bayt aralığı okur", "path, offset, size", "{ chunk, offset, nextOffset, totalBytes, eof }"),
        Api("cache.get", "storage", "Geçici önbellekten okur (kota dışı)", "key", "{ value }"),
        Api("cache.set", "storage", "Geçici önbelleğe yazar (LRU 1 MB)", "key, value", "{ saved }"),
        Api("cache.clear", "storage", "Önbelleği temizler", "", "{ cleared }"),
        Api("timer.cancelAll", "", "Tüm zamanlayıcıları iptal eder", "", "{ cancelled }"),
        Api("events.once", "events", "Konuya tek sefer abone olur", "topic", "{ subscribed }"),
        Api("power.wakeLock", "background", "Kısa süreli uyandırma (en fazla 60 sn)", "seconds", "{ held }"),
    )

    /** Makine okunur katalog (`docs --format json`). */
    fun json(): org.json.JSONArray {
        val arr = org.json.JSONArray()
        for (a in apis) {
            arr.put(
                org.json.JSONObject()
                    .put("method", a.method).put("permission", a.permission)
                    .put("summary", a.summary).put("params", a.params).put("returns", a.returns),
            )
        }
        return arr
    }

    /** Tüm izinler (key, grup, etiket, risk) — ajan araçı + ayar ekranı. */
    fun permissionsJson(): org.json.JSONArray {
        val arr = org.json.JSONArray()
        MiniAppPermissions.catalog.values.forEach { d ->
            arr.put(org.json.JSONObject().put("key", d.key).put("group", d.group).put("label", d.label).put("risk", d.risk))
        }
        return arr
    }

    private val byMethod: Map<String, Api> = apis.associateBy { it.method }

    fun find(method: String): Api? = byMethod[method]

    /** "device.*" gibi joker izinleri op'a göre çözer. */
    fun permissionFor(method: String, args: Map<String, Any?>): String {
        val api = byMethod[method] ?: return ""
        if (!api.permission.endsWith(".*")) return api.permission
        val op = (args["op"] as? String).orEmpty()
        val prefix = api.permission.removeSuffix("*")
        // op "clipboard.get" → izin "device.clipboard" (op'un ilk parçası)
        val first = op.substringBefore('.')
        return prefix + first
    }

    /** Otomatik API dokümanı (ajan + geliştirici ekranı). */
    fun markdown(): String {
        val sb = StringBuilder()
        sb.appendLine("# MiniApp API — otomatik doküman")
        sb.appendLine()
        sb.appendLine("Bu dosya `MiniAppApiCatalog.kt` içindeki katalogdan üretilir. Her çağrı")
        sb.appendLine("`{ ok: true, data }` veya `{ ok: false, error }` döner. JS'te `await minis.<isim>(...)`")
        sb.appendLine("olarak kullanılır; izin yoksa çağrı reddedilir ve günlüğe yazılır.")
        sb.appendLine()
        sb.appendLine("| Yöntem | İzin | Açıklama | Parametreler | Döner |")
        sb.appendLine("|---|---|---|---|---|")
        for (a in apis) {
            sb.appendLine("| `${a.method}` | ${if (a.permission.isEmpty()) "—" else "`${a.permission}`"} | ${a.summary} | ${a.params.ifEmpty { "—" }} | ${a.returns.ifEmpty { "—" }} |")
        }
        sb.appendLine()
        sb.appendLine("## İzinler")
        sb.appendLine()
        for (d in MiniAppPermissions.catalog.values) {
            sb.appendLine("- `${d.key}` — ${d.label}. ${d.desc}")
        }
        sb.appendLine()
        sb.appendLine("## Yaşam döngüsü kancaları")
        sb.appendLine()
        sb.appendLine("`main.js` içinde tanımlanırsa çağrılır: `onInstall()`, `onStart()`, `onResume()`,")
        sb.appendLine("`onPause()`, `onStop()`, `onDispose()`, `onUpdate(oldVersionCode)`, `onUninstall()`.")
        sb.appendLine("Layout uygulamalarında etkileşimler `onAction(id, value)` fonksiyonuna gelir.")
        return sb.toString()
    }
}
