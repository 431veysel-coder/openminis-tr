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
 *
 * [T-live-screen-session-persist] Oturum artık kalıcı: `untilMs/by` diske yazılır.
 * Süreç öldürülüp yeniden başlatıldığında süresi dolmamış oturum geri gelir
 * (aksi halde anahtar "açık" görünüp oturum "kapalı" kalıyordu — kullanıcı
 * "On, but the session has expired" çıkmazına düşüyordu). Süresi dolmuş oturum
 * geri gelmez ve kullanıcı anahtarı da kapanır.
 */
object LiveScreenSession {
    private const val PREFS = "live_screen_prefs"
    private const val KEY_USER_ENABLED = "user_enabled"
    private const val KEY_TTL_SEC = "ttl_sec"
    private const val KEY_UNTIL = "until_ms"
    private const val KEY_BY = "by"
    private const val KEY_CONSENT = "consent_v1"
    const val DEFAULT_TTL_SEC = 120
    const val MAX_TTL_SEC = 900
    const val MIN_TTL_SEC = 15

    /** Kullanıcıya sunulan hazır süre seçenekleri (saniye). */
    val TTL_PRESETS = listOf(60, 120, 300, 600, 900)

    data class State(
        val active: Boolean = false,
        val untilMs: Long = 0L,
        val by: String = "",   // "user" | "ai"
        val ttlSec: Int = DEFAULT_TTL_SEC,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var restored = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Uygulama açılışında / ilk okuma öncesi çağrılır (uygulama yeniden başladıysa). */
    fun ensureRestored(context: Context) = restoreOnce(context)

    /** Diskteki oturumu bir kez yükle (uygulama yeniden başladıysa). */
    private fun restoreOnce(context: Context) {
        if (restored) return
        restored = true
        val p = prefs(context)
        val until = p.getLong(KEY_UNTIL, 0L)
        val by = p.getString(KEY_BY, "") ?: ""
        if (until > System.currentTimeMillis()) {
            val ttl = ((until - System.currentTimeMillis() + 999) / 1000).toInt()
            _state.value = State(active = true, untilMs = until, by = by, ttlSec = ttl.coerceIn(MIN_TTL_SEC, MAX_TTL_SEC))
        } else if (until != 0L) {
            // Süresi dolmuş: temizle + kullanıcı anahtarını kapat (çıkmaz ekranı önle).
            p.edit().remove(KEY_UNTIL).remove(KEY_BY).putBoolean(KEY_USER_ENABLED, false).apply()
        }
    }

    /** İlk açılış onayı verildi mi? (Ekranın modele gönderileceğini bir kez sormak için.) */
    fun hasConsent(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CONSENT, false)

    fun grantConsent(context: Context) {
        prefs(context).edit().putBoolean(KEY_CONSENT, true).apply()
    }

    /** Kullanıcının ayarlardan "Canlı ekran" anahtarı (varsayılan: kapalı). */
    fun userEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_USER_ENABLED, false)

    fun setUserEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_USER_ENABLED, enabled).apply()
        if (enabled) start(context, ttlSec(context), "user") else stop(context)
    }

    fun ttlSec(context: Context): Int =
        prefs(context).getInt(KEY_TTL_SEC, DEFAULT_TTL_SEC).coerceIn(MIN_TTL_SEC, MAX_TTL_SEC)

    fun setTtlSec(context: Context, sec: Int) {
        prefs(context).edit().putInt(KEY_TTL_SEC, sec.coerceIn(MIN_TTL_SEC, MAX_TTL_SEC)).apply()
    }

    /** Oturumu açar/uzatır. Döner: yeni son kullanma zamanı (epoch ms). */
    fun start(context: Context, ttlSec: Int = ttlSec(context), by: String = "ai"): Long {
        restoreOnce(context)
        val ttl = ttlSec.coerceIn(MIN_TTL_SEC, MAX_TTL_SEC)
        val until = System.currentTimeMillis() + ttl * 1000L
        _state.value = State(active = true, untilMs = until, by = by, ttlSec = ttl)
        prefs(context).edit().putLong(KEY_UNTIL, until).putString(KEY_BY, by).apply()
        return until
    }

    /** Kullanıcı/ajan oturumu kayıtlı süre kadar uzatır (tavan MAX_TTL_SEC). */
    fun extend(context: Context, ttlSec: Int = ttlSec(context)): Long {
        val until = start(context, ttlSec, by = _state.value.by.ifBlank { "user" })
        return until
    }

    fun stop() {
        _state.value = State(active = false, untilMs = 0L, by = "", ttlSec = DEFAULT_TTL_SEC)
    }

    fun stop(context: Context) {
        prefs(context).edit().remove(KEY_UNTIL).remove(KEY_BY).apply()
        stop()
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

    /** [T-live-screen-session-test] Testler için: bellek durumu + disk anahtarları sıfırla. */
    internal fun resetForTest(context: Context) {
        restored = false
        _state.value = State()
        prefs(context).edit().clear().apply()
    }
}
