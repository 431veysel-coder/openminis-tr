package com.openminis.app.screenuse

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList

/**
 * [T-screen-use] Ekran kullanımı denetleyicisi: ajan telefon ekranını
 * kullandığında ("Ekranı kullanıyorum") göstergesi, fare imleci, duraklat /
 * devam / durdur / kalem modu ve kullanıcı müdahalesi.
 *
 * Kapı kuralı: `paused` ya da `stopped` ise ekrana dokunan araçlar
 * (ui_action, live_screen, android-a11y-cli) çalışmaz; ajan kullanıcının
 * müdahalesini görür ve bekler. `resume()` kapıyı açar.
 */
object ScreenUseController {
    enum class Phase { IDLE, WORKING, PAUSED, DONE, STOPPED }

    data class State(
        val phase: Phase = Phase.IDLE,
        val label: String = "",
        val pen: Boolean = false,
        // [T-screen-off-pause] Duraklama nedeni: "user" ya da "screen_off"
        val reason: String = "",
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var appContext: Context? = null

    private val listeners = CopyOnWriteArrayList<(State) -> Unit>()

    fun addListener(l: (State) -> Unit) { listeners.add(l) }
    fun removeListener(l: (State) -> Unit) { listeners.remove(l) }

    private fun set(s: State) {
        _state.value = s
        listeners.forEach { runCatching { it(s) } }
    }

    /** Ajan ekranı kullanmaya başlıyor: "Ekranı kullanıyorum" rozeti + fare. */
    fun begin(context: Context, label: String) {
        appContext = context.applicationContext
        set(_state.value.copy(phase = Phase.WORKING, label = label))
        ScreenUseOverlay.onState(context, _state.value)
    }

    /** İşlem bitti: "Bitti ✓" kısa süre görünür, sonra kaybolur. */
    fun end(context: Context, ok: Boolean, label: String = "") {
        appContext = context.applicationContext
        val next = _state.value.copy(phase = if (ok) Phase.DONE else Phase.IDLE, label = label)
        set(next)
        ScreenUseOverlay.onState(context, next)
        if (ok) ScreenUseOverlay.scheduleIdleHide()
    }

    fun pause(context: Context, reason: String = "user") {
        appContext = context.applicationContext
        val next = _state.value.copy(phase = Phase.PAUSED, reason = reason)
        set(next)
        ScreenUseOverlay.onState(context, next)
    }

    /**
     * [T-screen-off-pause] Ekran kapalıysa ve kullanıcı "ekran kapalıyken
     * duraklat" tercihini açtıysa ekran işlemini duraklatır. Döner: duraklatıldı mı?
     */
    fun pauseIfScreenOff(context: Context): Boolean {
        if (!ScreenUsePrefs.pauseOnScreenOff(context)) return false
        val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        if (pm != null && !pm.isInteractive) {
            pause(context, reason = "screen_off")
            return true
        }
        return false
    }

    fun resume(context: Context) {
        appContext = context.applicationContext
        val next = _state.value.copy(phase = Phase.WORKING, reason = "")
        set(next)
        ScreenUseOverlay.onState(context, next)
    }

    /** Kullanıcı ekranı devraldı: işlem durduruldu, ajan bilgilendirilir. */
    fun stop(context: Context) {
        appContext = context.applicationContext
        val next = _state.value.copy(phase = Phase.STOPPED)
        set(next)
        ScreenUseOverlay.onState(context, next)
    }

    /** Yeni bir ajan turu başlarken durdurma bayrağını temizle. */
    fun reset() {
        if (_state.value.phase == Phase.STOPPED || _state.value.phase == Phase.PAUSED) {
            set(_state.value.copy(phase = Phase.IDLE, label = ""))
        }
    }

    /** Ekranı kullanan araçlar bu kapıyı kontrol eder. */
    fun isBlocked(): Boolean {
        val p = _state.value.phase
        return p == Phase.PAUSED || p == Phase.STOPPED
    }

    fun blockedMessage(): String = when (_state.value.phase) {
        Phase.PAUSED -> if (_state.value.reason == "screen_off") {
            "Error: Ekran kapalı — 'ekran kapalıyken duraklat' tercihi açık. Kullanıcı ekranı açıp devam edene kadar ekrana dokunma."
        } else {
            "Error: Kullanıcı ekran kullanımını DURAKLATTI. Kullanıcı devam edene kadar ekrana dokunma; " +
                "kısa bir durum özeti ver ve bekle."
        }
        Phase.STOPPED -> "Error: Kullanıcı ekranı DEVRALDI (durdurdu). Bu turda ekrana dokunma; kullanıcının talimatını bekle."
        else -> ""
    }

    /** Fare imlecinin hedefe hareketi (ekranda canlı görünür). */
    fun pointer(x: Float, y: Float, x2: Float? = null, y2: Float? = null) {
        val ctx = appContext ?: return
        ScreenUseOverlay.movePointer(ctx, x, y, x2, y2)
    }

    fun setPen(context: Context, enabled: Boolean) {
        appContext = context.applicationContext
        val next = _state.value.copy(pen = enabled)
        set(next)
        ScreenUseOverlay.onState(context, next)
    }
}
