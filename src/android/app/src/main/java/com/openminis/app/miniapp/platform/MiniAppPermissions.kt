package com.openminis.app.miniapp.platform

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-miniapp-platform] İzin kataloğu + izin deposu.
 *
 * Katalog tek doğruluk kaynağıdır: manifest doğrulaması, köprü erişim denetimi,
 * izin ekranı ve API dokümanı üretimi aynı listeden okur.
 *
 * Kullanıcı onayı: kurulumda istenen izinler onaylanır; sonradan
 * [MiniAppPermissionStore.set] ile tek tek geri alınabilir. İzin yoksa köprü
 * çağrısı [PermissionDenied] üretir ve günlüğe yazılır.
 */
object MiniAppPermissions {

    data class Def(val key: String, val group: String, val label: String, val desc: String, val risk: String = "normal")

    val catalog: Map<String, Def> = listOf(
        Def("files.read", "Dosyalar", "Kendi dosyalarını oku", "Uygulamanın kendi klasöründeki dosyaları okur.", "normal"),
        Def("files.write", "Dosyalar", "Kendi dosyalarına yaz", "Kendi klasöründe dosya oluşturur, değiştirir, siler.", "normal"),
        Def("storage", "Depolama", "Yerel veri sakla", "Anahtar-değer deposu (kotayla sınırlı).", "normal"),
        Def("net.http", "Ağ", "Ağ isteği at", "HTTPS istekleri (manifest allowedHosts ile sınırlanabilir).", "dikkat"),
        Def("device.battery", "Cihaz", "Pil bilgisi", "Pil seviyesi ve şarj durumu.", "normal"),
        Def("device.alarm", "Cihaz", "Alarm kur", "Sistem saatine alarm/hatırlatıcı ekler.", "dikkat"),
        Def("device.notification", "Cihaz", "Bildirim gönder", "Kullanıcıya bildirim gönderir.", "dikkat"),
        Def("device.location", "Cihaz", "Konum", "Son bilinen/istenen konum.", "yüksek"),
        Def("device.clipboard", "Cihaz", "Pano", "Panoya okur/yazar.", "dikkat"),
        Def("device.speak", "Cihaz", "Sesli oku", "Metin okur (TTS).", "normal"),
        Def("device.info", "Cihaz", "Cihaz bilgisi", "Model, Android sürümü, ekran boyutu.", "normal"),
        Def("device.wifi", "Cihaz", "Ağ durumu", "Bağlantı türü ve Wi-Fi durumu.", "dikkat"),
        Def("device.sound", "Cihaz", "Ses/medya", "Ses çalma veya kayıt (uygulama içi).", "yüksek"),
        Def("device.camera", "Cihaz", "Kamera", "Kamera erişimi (sistem izni ayrıca gerekir).", "yüksek"),
        Def("device.record", "Cihaz", "Ses kaydı", "Mikrofonla ses kaydı (sistem izni ayrıca gerekir).", "yüksek"),
        Def("device.audio", "Cihaz", "Ses oynatma", "Uygulamanın kendi klasöründeki sesi çalar.", "normal"),
        Def("device.photos", "Cihaz", "Fotoğraf listesi", "Galeriden son fotoğrafların ad/boyut listesi.", "yüksek"),
        Def("device.bluetooth", "Cihaz", "Bluetooth", "Bluetooth durumu (sistem izni ayrıca gerekir).", "yüksek"),
        Def("device.nfc", "Cihaz", "NFC", "NFC etki alanı dışında salt bilgi.", "yüksek"),
        Def("device.contacts", "Cihaz", "Kişiler", "Kişi listesine erişim.", "yüksek"),
        Def("device.calendar", "Cihaz", "Takvim", "Takvim etkinlikleri.", "yüksek"),
        Def("ui.patch", "Arayüz", "Ekran yaması", "UiPatch ile ekrana çip/not/şerit ekler.", "dikkat"),
        Def("ui.layout", "Arayüz", "Kendi arayüzü", "JSON layout ile Compose arayüz çizer.", "normal"),
        Def("events", "Olaylar", "Sistem olayları", "Pil, ekran, saat, ağ değişimlerini dinler.", "dikkat"),
        Def("bus", "İletişim", "MiniApp mesajlaşması", "Olay veri yolu ile diğer MiniApp'lere/ajana mesaj.", "dikkat"),
        Def("notify", "Bildirim", "Kendi bildirimi", "Bildirim kanalı üzerinden mesaj gönderir.", "normal"),
        Def("widget", "Ana ekran", "Widget güncelle", "Ana ekran widget'ına metin yazar.", "normal"),
        Def("background", "Yaşam döngüsü", "Arka planda çalış", "Arka plana geçince kısa görev sürdürür.", "dikkat"),
        Def("agent", "Ajan", "Ajanla mesajlaş", "Ana ajana olay/mesaj gönderir.", "normal"),
        // [T-miniapp-v2-perms] v2: ayar şemasına yazma + paylaşım sayfası.
        Def("config", "Ayarlar", "Kendi ayarlarını oku/yaz", "Manifest `settings` şemasına uygun ayar değerleri (config/settings.json).", "normal"),
        Def("share", "Paylaşım", "Paylaşım sayfası", "Metni sistem paylaşım sayfasına gönderir (kullanıcı hedefi seçer).", "dikkat"),
    ).associateBy { it.key }

    fun label(key: String): String = catalog[key]?.label ?: key

    fun describe(keys: List<String>): String =
        keys.joinToString(", ") { "$it (${label(it)})" }
}

class PermissionDenied(message: String) : Exception(message)

/** Uygulama başına onaylı izin kümesi — kalıcı (SharedPreferences). */
object MiniAppPermissionStore {
    private const val PREFS = "miniapp_permissions"
    private const val KEY = "grants_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    internal fun readAll(context: Context): MutableMap<String, MutableSet<String>> {
        val out = LinkedHashMap<String, MutableSet<String>>()
        val raw = prefs(context).getString(KEY, "") ?: ""
        if (raw.isBlank()) return out
        runCatching {
            val o = JSONObject(raw)
            o.keys().forEach { id ->
                val set = LinkedHashSet<String>()
                o.optJSONArray(id)?.let { a -> for (i in 0 until a.length()) set += a.optString(i) }
                out[id] = set
            }
        }
        return out
    }

    private fun writeAll(context: Context, all: Map<String, Set<String>>) {
        val o = JSONObject()
        all.forEach { (id, set) -> o.put(id, JSONArray(set.toList())) }
        prefs(context).edit().putString(KEY, o.toString()).apply()
    }

    fun granted(context: Context, appId: String): Set<String> =
        readAll(context)[appId] ?: emptySet()

    /** Kurulum/onay: istenen izinleri kaydet (önceki onayları korur). */
    fun grant(context: Context, appId: String, keys: Collection<String>) {
        val all = readAll(context)
        val set = all.getOrPut(appId) { LinkedHashSet() }
        set += keys.filter { it in MiniAppPermissions.catalog }
        writeAll(context, all)
    }

    fun revoke(context: Context, appId: String, key: String) {
        val all = readAll(context)
        all[appId]?.remove(key) ?: return
        writeAll(context, all)
    }

    fun set(context: Context, appId: String, key: String, allowed: Boolean) {
        if (allowed) grant(context, appId, listOf(key)) else revoke(context, appId, key)
    }

    fun clear(context: Context, appId: String) {
        val all = readAll(context)
        if (all.remove(appId) != null) writeAll(context, all)
    }

    fun isGranted(context: Context, appId: String, key: String): Boolean =
        key in granted(context, appId)

    /** Köprü erişim denetimi: izin yoksa [PermissionDenied]. */
    fun require(context: Context, appId: String, key: String) {
        if (key.isEmpty()) return
        if (!isGranted(context, appId, key)) {
            MiniAppAudit.record(context, appId, "denied", "izin yok: $key", denied = true)
            throw PermissionDenied("izin reddedildi: $key (${MiniAppPermissions.label(key)})")
        }
    }
}
