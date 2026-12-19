package com.openminis.app.screenuse

import android.content.Context

/** [T-screen-off-pause] Ekran kullanımı tercihleri (ayarlardan yönetilir). */
object ScreenUsePrefs {
    private const val PREFS = "screen_use_prefs"
    private const val KEY_PAUSE_ON_SCREEN_OFF = "pause_on_screen_off"

    /** Ekran kapandığında ajanın ekran işlemi duraklatılsın mı? (varsayılan: hayır) */
    fun pauseOnScreenOff(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_PAUSE_ON_SCREEN_OFF, false)

    fun setPauseOnScreenOff(context: Context, value: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_PAUSE_ON_SCREEN_OFF, value).apply()
    }
}
