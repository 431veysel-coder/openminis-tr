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
        Api("files.size", "files.read", "Dosya bayt boyutu", "path", "{ exists, bytes }"),
        Api("files.readChunk", "files.read", "Büyük dosyayı parça parça okur", "path, offset, size?", "{ chunk, nextOffset, totalBytes, eof }"),
        Api("files.append", "files.write", "Dosyanın sonuna parça ekler", "path, chunk", "{ appended, size }"),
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
        Api("apps.call", "", "Başka uygulamanın dışa açtığı fonksiyonu çağırır (izin/döngü denetimli)", "export, args?, stack?", "{ result }"),
    )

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
