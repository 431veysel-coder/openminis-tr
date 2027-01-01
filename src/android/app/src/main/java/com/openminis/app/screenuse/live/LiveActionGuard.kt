package com.openminis.app.screenuse.live

/**
 * [T-canli-ekran-00-guvenlik] Canlı oturumda modelin çağırabileceği eylemler
 * için saf koruma mantığı (Android bağımlılığı yok → JVM testinde koşar).
 *
 * Kurallar (atölye 02.2 + Faz 0.2):
 *  - `READ`    (screen_read, apps, notifications, stop_live, status) → otomatik.
 *  - `NAV`     (tap, swipe, key, home, launch) → ilk çağrı `needConfirm`;
 *              kullanıcı onayladıysa [NAV_CONFIRM_WINDOW_MS] boyunca tekrar sorulmaz.
 *  - `WRITE`   (text) → her çağrı `needConfirm`.
 *  - `BANNED`  (payment, install, uninstall, settings_write, password, share) → ret.
 *  - `UNKNOWN` → ret (bilinmeyen araç).
 *  - Hız sınırı: [MAX_PER_MINUTE] eylem / 60 sn; aşan çağrı ret.
 *  - `paused` (kullanıcı duraklattı) → tüm eylemler ret.
 */
object LiveActionGuard {

    const val MAX_PER_MINUTE = 30
    const val NAV_CONFIRM_WINDOW_MS = 60_000L
    const val WINDOW_MS = 60_000L

    enum class Kind { READ, NAV, WRITE, BANNED, UNKNOWN }

    data class Decision(
        val allowed: Boolean,
        val needConfirm: Boolean = false,
        val reason: String? = null,
    )

    val READ_ACTIONS: Set<String> = setOf(
        "screen_read", "apps", "notifications", "stop_live", "status",
        // [T-canli-ekran-02-arac] görev devri + kullanıcıya devir: cihazı doğrudan değiştirmez.
        "delegate_task", "hand_to_user",
    )
    val NAV_ACTIONS: Set<String> = setOf("tap", "swipe", "key", "home", "launch")
    val WRITE_ACTIONS: Set<String> = setOf("text")
    val BANNED_ACTIONS: Set<String> = setOf(
        "payment", "install", "uninstall", "settings_write", "password", "share",
    )

    fun kindOf(name: String): Kind = when (name.lowercase()) {
        in READ_ACTIONS -> Kind.READ
        in NAV_ACTIONS -> Kind.NAV
        in WRITE_ACTIONS -> Kind.WRITE
        in BANNED_ACTIONS -> Kind.BANNED
        else -> Kind.UNKNOWN
    }

    /** Eylem sayacı + navigasyon onay penceresi (oturum başına bir tane). */
    class Ledger {
        private val stamps = ArrayDeque<Long>()
        private var navApprovedUntilMs = 0L

        private fun prune(nowMs: Long) {
            while (stamps.isNotEmpty() && nowMs - stamps.first() > WINDOW_MS) stamps.removeFirst()
        }

        fun countInWindow(nowMs: Long): Int {
            prune(nowMs)
            return stamps.size
        }

        fun navConfirmed(nowMs: Long): Boolean = navApprovedUntilMs > nowMs

        /** Kullanıcı navigasyonu onayladı → pencere aç. */
        fun confirmNav(nowMs: Long) {
            navApprovedUntilMs = nowMs + NAV_CONFIRM_WINDOW_MS
        }

        fun record(nowMs: Long) {
            prune(nowMs)
            stamps.addLast(nowMs)
        }

        fun reset() {
            stamps.clear()
            navApprovedUntilMs = 0L
        }
    }

    /**
     * Karar ver. [userConfirmed] = kullanıcı bu çağrı için onay verdi mi
     * (çağıran onay diyaloğundan sonra true geçer).
     */
    fun decide(
        ledger: Ledger,
        name: String,
        nowMs: Long,
        paused: Boolean = false,
        userConfirmed: Boolean = false,
    ): Decision {
        if (paused) return Decision(false, reason = "paused")
        val kind = kindOf(name)
        if (kind == Kind.UNKNOWN) return Decision(false, reason = "bilinmeyen araç: $name")
        if (kind == Kind.BANNED) return Decision(false, reason = "yasak eylem: $name")
        if (kind == Kind.READ) return Decision(true)

        // WRITE ve NAV: onay kapısı
        val navAutoOk = kind == Kind.NAV && ledger.navConfirmed(nowMs)
        if (!navAutoOk && !userConfirmed) {
            return Decision(false, needConfirm = true, reason = "kullanıcı onayı gerekli: $name")
        }
        if (ledger.countInWindow(nowMs) >= MAX_PER_MINUTE) {
            return Decision(false, reason = "hız sınırı: dakikada en çok $MAX_PER_MINUTE eylem")
        }
        // Pencere ilk onayla açılır; sonraki navigasyonlar onu UZATMAZ (60 sn sabit).
        if (kind == Kind.NAV && !navAutoOk) ledger.confirmNav(nowMs)
        ledger.record(nowMs)
        return Decision(true)
    }
}
