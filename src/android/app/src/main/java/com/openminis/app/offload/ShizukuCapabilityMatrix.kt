package com.openminis.app.offload

/**
 * [T-shizuku-capability-matrix] Hangi Android yeteneği hangi yolla (Shizuku / su /
 * erişilebilirlik) çalışır ve kullanıcıya ne söylenir. Saf veri + saf karar
 * fonksiyonları — Android bağımlılığı yok, JVM testinde doğrudan koşar.
 */
enum class ShizukuRoute(val label: String, val hint: String) {
    SHIZUKU("Shizuku", "Shizuku servisi çalışıyor"),
    SU("Kök (su)", "Magisk/KernelSU su"),
    ACCESSIBILITY("Erişilebilirlik", "Ekran okuma/yazma servisi"),
    NONE("Yok", "Bu özellik için erişim gerekli"),
}

enum class ShizukuState { READY, INSTALLED_NOT_RUNNING, NOT_INSTALLED, UNKNOWN }

data class ShizukuCapability(
    val id: String,
    val title: String,
    val description: String,
    val requiresSu: Boolean = false,
    /** Shizuku yolu bu yetenek için yeterli mi? */
    val shizukuEnough: Boolean = true,
    val danger: Boolean = false,
)

object ShizukuCapabilityMatrix {

    /** 15 yetenek: okuma işleri Shizuku ile, sistem değiştirenler yıkıcı işaretli. */
    val CAPABILITIES: List<ShizukuCapability> = listOf(
        ShizukuCapability("pm_list", "Paket listesi", "Kurulu uygulamaları listele"),
        ShizukuCapability("pm_grant", "İzin ver", "pm grant ile uygulama izni ver", danger = true),
        ShizukuCapability("pm_revoke", "İzin kaldır", "pm revoke ile izni geri al", danger = true),
        ShizukuCapability("settings_get", "Ayar oku", "settings get ile sistem ayarı oku"),
        ShizukuCapability("settings_put", "Ayar yaz", "settings put ile sistem ayarı yaz", danger = true),
        ShizukuCapability("am_force_stop", "Uygulama durdur", "am force-stop ile süreç kapatma", danger = true),
        ShizukuCapability("dumpsys_battery", "Pil dökümü", "dumpsys battery"),
        ShizukuCapability("dumpsys_meminfo", "Bellek dökümü", "dumpsys meminfo"),
        ShizukuCapability("input_keyevent", "Tuş gönder", "input keyevent"),
        ShizukuCapability("input_text", "Metin yaz", "input text ile odaklı alana yazma", danger = true),
        ShizukuCapability("screen_capture", "Ekran görüntüsü", "screencap ile ekran al"),
        ShizukuCapability("screen_off", "Ekranı kapat", "input keyevent KEYCODE_POWER", danger = true),
        ShizukuCapability("wifi_scan", "Wi-Fi tarama", "cmd wifi ile ağ taraması"),
        ShizukuCapability("appops_set", "AppOps yaz", "cmd appops set", danger = true),
        ShizukuCapability(
            "reboot", "Yeniden başlat", "reboot",
            requiresSu = true, shizukuEnough = false, danger = true,
        ),
    )

    fun byId(id: String): ShizukuCapability? = CAPABILITIES.firstOrNull { it.id == id }

    /**
     * Yol seçimi: su/Shizuku-yetersiz işler yalnız kökle; aksi hâlde Shizuku
     * READY ise Shizuku, değilse NONE.
     */
    fun routeFor(cap: ShizukuCapability, state: ShizukuState, suAvailable: Boolean): ShizukuRoute = when {
        cap.requiresSu || !cap.shizukuEnough -> if (suAvailable) ShizukuRoute.SU else ShizukuRoute.NONE
        state == ShizukuState.READY -> ShizukuRoute.SHIZUKU
        else -> ShizukuRoute.NONE
    }

    /** Durum → kullanıcıya gösterilecek (başlık, açıklama) çifti. */
    fun stateLine(state: ShizukuState, suAvailable: Boolean): Pair<String, String> {
        val (l, s) = when (state) {
            ShizukuState.READY -> "✓ Shizuku hazır" to "Yükseltilmiş komutlar açık"
            ShizukuState.INSTALLED_NOT_RUNNING -> "◐ Shizuku kurulu, servis çalışmıyor" to "Shizuku uygulamasından başlat"
            ShizukuState.NOT_INSTALLED -> "✗ Shizuku kurulu değil" to "Kurulum sayfasını aç"
            ShizukuState.UNKNOWN -> "? Shizuku durumu bilinmiyor" to "Yenile'ye bas"
        }
        return if (suAvailable) (l + " · kök var") to (s + "; su yedek yol") else l to s
    }

    /** Yetenekleri yola göre grupla — ekran yol başlıklarıyla böler. */
    fun grouped(state: ShizukuState, suAvailable: Boolean): Map<ShizukuRoute, List<ShizukuCapability>> =
        CAPABILITIES.groupBy { routeFor(it, state, suAvailable) }

    /** Yıkıcı yetenek her zaman onay ister; diğerleri yalnız "her seferinde sor". */
    fun needsConfirm(cap: ShizukuCapability, alwaysAsk: Boolean = false): Boolean = cap.danger || alwaysAsk

    /**
     * Komut güvenlik denetimi: kabuk operatörleri ve yönlendirmeler reddedilir.
     * Dönüş: hata mesajı ya da null (güvenli).
     */
    fun validateCommand(command: String): String? {
        val c = command.trim()
        if (c.isEmpty()) return "komut boş"
        if (c.length > 4000) return "komut çok uzun (en çok 4000 karakter)"
        val bad = listOf(";", "&&", "||", "|", "$(", "`", "\n", ">", "<")
        val hit = bad.firstOrNull { c.contains(it) }
        if (hit != null) return "kabuk operatörü reddedildi: $hit"
        return null
    }
}
