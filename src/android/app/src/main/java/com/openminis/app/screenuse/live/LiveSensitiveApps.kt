package com.openminis.app.screenuse.live

import android.content.Context

/**
 * [T-canli-ekran-00-guvenlik] Hassas uygulama filtresi (Faz 0.3).
 *
 * Ön plandaki paket banka / ödeme / parola yöneticisi listesindeyse canlı
 * oturum o kareyi modele **göndermez** (kare atlanır, sayaç artar). Liste
 * kullanıcı ayarıyla kapatılabilir (`live_screen_prefs/sensitive_apps_enabled`,
 * **varsayılan AÇIK** — koruma önce gelir).
 *
 * Liste bilinçli olarak kısa ve eklentiye açık: tam paket adı ya da önek.
 */
object LiveSensitiveApps {

    private const val PREFS = "live_screen_prefs"
    private const val KEY_ENABLED = "sensitive_apps_enabled"

    /** Tam paket adı ya da önek (nokta ile biter). */
    val DEFAULT_PATTERNS: List<String> = listOf(
        // Bankacılık / ödeme (örnek çekirdek; kullanıcı listeyi genişletebilir)
        "com.android.vending",            // Play Store — ödeme akışı
        "com.google.android.apps.wallet",
        "com.google.android.apps.nbu.paisa",
        "com.paypal.android.p2pmobile",
        "com.venmo",
        "com.blockchain",
        "com.coinbase.android",
        // Parola yöneticileri
        "com.agilebits.onepassword",
        "com.x8bit.bitwarden",
        "com.lastpass.lpm",
        "com.dashlane",
        "com.keepersecurity.passwordmanager",
        // Kimlik doğrulayıcılar
        "com.google.android.apps.authenticator2",
        "com.authy.authy",
    )

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, true)

    fun setEnabled(ctx: Context, on: Boolean) =
        prefs(ctx).edit().putBoolean(KEY_ENABLED, on).apply()

    /** Paket hassas listesinde mi? [extra] kullanıcı listesi (varsa) ile birleşir. */
    fun isSensitive(pkg: String?, extra: List<String> = emptyList()): Boolean {
        val p = pkg?.trim()?.lowercase().orEmpty()
        if (p.isEmpty()) return false
        return (DEFAULT_PATTERNS + extra).any { pat ->
            val q = pat.trim().lowercase()
            q.isNotEmpty() && (p == q || p.startsWith(if (q.endsWith(".")) q else "$q."))
        }
    }

    /** Bu kare gönderilsin mi? (false = atla) */
    fun shouldSkipFrame(ctx: Context, pkg: String?, extra: List<String> = emptyList()): Boolean =
        pkg != null && enabled(ctx) && isSensitive(pkg, extra)
}
