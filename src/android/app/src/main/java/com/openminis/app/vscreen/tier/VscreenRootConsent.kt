package com.openminis.app.vscreen.tier

import android.content.Context

/**
 * [T-canli-ekran-00-guvenlik] `VscreenTier.ROOT` kullanıcı onayı kapısı (Faz 0.6).
 *
 * ROOT kademesi `app_process`'i root uid ile çalıştırır — en güçlü kademe.
 * Varsayılan **kapalı**; kullanıcı Ayarlar → Arka plan → "Sanal ekran (root)"
 * anahtarını açmadan orchestrator ROOT'u denemez (SHIZUKU / NATIVE kalır).
 */
object VscreenRootConsent {
    private const val PREFS = "vscreen_root_prefs"
    private const val KEY = "root_optin"

    fun allowed(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setAllowed(ctx: Context, on: Boolean) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
}
