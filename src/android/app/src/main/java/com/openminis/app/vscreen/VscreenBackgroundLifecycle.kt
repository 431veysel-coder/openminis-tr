package com.openminis.app.vscreen

import android.content.Context
import android.os.BatteryManager

/**
 * [T-canli-ekran-06-vscreen] Sanal ekranın **arka plan** yaşam döngüsü.
 *
 * Karar K3 (kullanıcı): anahtar açılıp kapatılabilir, varsayılan **açık**.
 * Kurallar (atölye 01-plani/02-akis §7):
 *  - Anahtar kapatılınca yeni ekran açılmaz, açık ekranlar `destroy` edilir.
 *  - Ekran kapalıyken kare üretilmez (çağıran taraf `framesAllowed()` bakar).
 *  - Pil < %15 iken yeni ekran açılmaz; oturum "duraklatıldı" notu verilir.
 *
 * Saf karar (JVM testi): [canCreate] ve [framesAllowed]; Android'e bağlı olan
 * kısım pil okuma + [applyPref] destroy turu.
 */
object VscreenBackgroundLifecycle {

    const val MIN_BATTERY_PERCENT = 15

    /** Yeni sanal ekran açılabilir mi? */
    fun canCreate(prefEnabled: Boolean, batteryPercent: Int?): Pair<Boolean, String?> {
        if (!prefEnabled) return false to "sanal ekran arka planı kapalı (Ayarlar → Canlı ekran)"
        if (batteryPercent != null && batteryPercent < MIN_BATTERY_PERCENT) {
            return false to "pil %$batteryPercent — sanal ekran açılmadı (pil > %$MIN_BATTERY_PERCENT gerekli)"
        }
        return true to null
    }

    /** Kare üretimi sürebilir mi? (ekran kapalıysa hayır) */
    fun framesAllowed(screenOn: Boolean): Boolean = screenOn

    fun batteryPercent(ctx: Context): Int? = runCatching {
        val mgr = ctx.applicationContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        mgr?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
    }.getOrNull()

    /** Kullanıcı anahtarı değişti: kapatınca tüm açık sanal ekranları kaldır. */
    fun applyPref(ctx: Context, enabled: Boolean): Int {
        VscreenBackgroundPrefs.setEnabled(ctx, enabled)
        if (enabled) return 0
        var destroyed = 0
        for (s in runCatching { VirtualScreenManager.list() }.getOrDefault(emptyList())) {
            runCatching { VirtualScreenManager.destroy(s.displayId) }
            destroyed++
        }
        return destroyed
    }
}
