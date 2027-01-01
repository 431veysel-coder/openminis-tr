package com.openminis.app.vscreen

import android.content.Context

/**
 * [T-canli-ekran-05-arayuz] Sanal ekranın **arka planda** kullanılabilmesi için
 * kullanıcı anahtarı (karar K3: açılıp kapatılabilir, varsayılan **açık**).
 *
 * Kapatıldığında yeni sanal ekran açılmaz ve açık olanlar `destroy` edilir
 * ([VscreenBackgroundLifecycle]).
 */
object VscreenBackgroundPrefs {
    private const val PREFS = "vscreen_background_prefs"
    private const val KEY = "enabled"

    fun enabled(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun setEnabled(ctx: Context, on: Boolean) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY, on).apply()
}
