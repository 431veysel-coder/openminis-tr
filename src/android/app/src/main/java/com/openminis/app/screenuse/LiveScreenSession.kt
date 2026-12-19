package com.openminis.app.screenuse

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [T-live-screen-session] Canlı ekran okuma **her zaman açık değildir**:
 * ihtiyaç olduğunda kullanıcı (ayarlardaki anahtar) ya da yapay zekâ
 * (`live_screen action=start`) bir oturum açar; oturum TTL ile kendiliğinden
 * kapanır, tekrar `start` ile uzatılabilir, `stop` ile hemen kapatılabilir.
 * Böylece çağrı tekrarlanabilir ve isteğe bağlıdır — sürekli tarama yok.
 */
object LiveScreenSession {
    private const val PREFS = "live_screen_prefs"
    private const val KEY_USER_ENABLED = "user_enabled"
    private const val KEY_TTL_SEC = "ttl_sec"
    const val DEFAULT_TTL_SEC = 120
    const val MAX_TTL_SEC = 900

    data class State(
        val active: Boolean = false,
        val untilMs: Long = 0L,
        val by: String = "",   // "user" | "ai"
        val ttlSec: Int = DEFAULT_TTL_SEC,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Kullanıcının ayarlardan "Canlı ekran" anahtarı (varsayılan: kapalı). */
    fun userEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_USER_ENABLED, false)

    fun setUserEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_USER_ENABLED, enabled).apply()
        if (enabled) start(context, ttlSec(context), "user") else stop()
    }

    fun ttlSec(context: Context): Int =
        prefs(context).getInt(KEY_TTL_SEC, DEFAULT_TTL_SEC).coerceIn(15, MAX_TTL_SEC)

    fun setTtlSec(context: Context, sec: Int) {
        prefs(context).edit().putInt(KEY_TTL_SEC, sec.coerceIn(15, MAX_TTL_SEC)).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Oturumu açar/uzatır. Döner: yeni son kullanma zamanı (epoch ms). */
    fun start(context: Context, ttlSec: Int = ttlSec(context), by: String = "ai"): Long {
        val ttl = ttlSec.coerceIn(15, MAX_TTL_SEC)
        val until = System.currentTimeMillis() + ttl * 1000L
        _state.value = State(active = true, untilMs = until, by = by, ttlSec = ttl)
        return until
    }

    fun stop() {
        _state.value = State(active = false, untilMs = 0L, by = "", ttlSec = DEFAULT_TTL_SEC)
    }

    /** Oturum hâlâ geçerli mi? Süresi dolduysa kapatır ve false döner. */
    fun isActive(): Boolean {
        val s = _state.value
        if (!s.active) return false
        if (System.currentTimeMillis() >= s.untilMs) {
            stop()
            return false
        }
        return true
    }

    fun remainingSec(): Int {
        val s = _state.value
        if (!s.active) return 0
        val left = s.untilMs - System.currentTimeMillis()
        return if (left <= 0) 0 else ((left + 999) / 1000).toInt()
    }
}
