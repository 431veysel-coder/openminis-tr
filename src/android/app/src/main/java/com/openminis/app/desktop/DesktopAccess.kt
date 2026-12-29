package com.openminis.app.desktop

import android.content.Context
import com.openminis.app.screenuse.ScreenUsePrefs
import com.openminis.app.screenuse.live.LiveInterventionPrefs

/**
 * [T-miniapp-platform] Masaüstü tercihleri (kalıcı).
 *
 * Dört anahtar:
 *  - `aiView`      yapay zekâ masaüstünü görebilsin (ekran görüntüsü/okuma)
 *  - `aiControl`   yapay zekâ masaüstünü kullanabilsin (dokunma/girdi)
 *  - `concurrent`  kullanıcı + yapay zekâ aynı anda kullanabilsin
 *  - `mirror`      sohbette yapılan işlemler masaüstünde "son olaylar" şeridine yansısın
 *
 * Varsayılanlar: görme/kullanma KAPALI (izinsiz erişim yok), eşzamanlılık AÇIK,
 * yansıtma AÇIK.
 */
object DesktopPrefs {
    private const val PREFS = "desktop_prefs"
    private const val K_AI_VIEW = "ai_view"
    private const val K_AI_CONTROL = "ai_control"
    private const val K_CONCURRENT = "concurrent"
    private const val K_MIRROR = "mirror"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun aiView(context: Context): Boolean = prefs(context).getBoolean(K_AI_VIEW, false)
    fun setAiView(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(K_AI_VIEW, on).apply()
        if (!on) prefs(context).edit().putBoolean(K_AI_CONTROL, false).apply() // kontrol görmeden olmaz
    }

    fun aiControl(context: Context): Boolean = prefs(context).getBoolean(K_AI_CONTROL, false)
    fun setAiControl(context: Context, on: Boolean) {
        if (on && !aiView(context)) prefs(context).edit().putBoolean(K_AI_VIEW, true).apply()
        prefs(context).edit().putBoolean(K_AI_CONTROL, on).apply()
    }

    fun concurrent(context: Context): Boolean = prefs(context).getBoolean(K_CONCURRENT, true)
    fun setConcurrent(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean(K_CONCURRENT, on).apply()

    fun mirror(context: Context): Boolean = prefs(context).getBoolean(K_MIRROR, true)
    fun setMirror(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean(K_MIRROR, on).apply()

    internal fun resetForTest(context: Context) = prefs(context).edit().clear().commit()
}

/**
 * [T-miniapp-platform] Hibrit ekran erişimi denetleyicisi.
 *
 * İki yöntem birlikte çalışır:
 *  1. Masaüstü anahtarları ([DesktopPrefs]) — kullanıcının bu ekran için verdiği izin.
 *  2. Mevcut canlı ekran kapısı ([LiveInterventionPrefs.enabled]) ve ekran-kapanınca-duraklat
 *     tercihi ([ScreenUsePrefs.pauseOnScreenOff]) — uygulama genelindeki ekran kullanım kapısı.
 *
 * Efektif görme = masaüstü izni VE canlı ekran kapısı açık. Efektif kontrol = efektif görme
 * VE masaüstü kontrol izni. Kullanıcı iki yerden de kapatabilir; hiçbiri tek başına yetmez.
 */
object DesktopAccessController {

    data class State(
        val aiView: Boolean,
        val aiControl: Boolean,
        val concurrent: Boolean,
        val mirror: Boolean,
        val liveGate: Boolean,
        val pauseOnScreenOff: Boolean,
    ) {
        val canAiView: Boolean get() = aiView && liveGate
        val canAiControl: Boolean get() = canAiView && aiControl
    }

    fun state(context: Context): State = State(
        aiView = DesktopPrefs.aiView(context),
        aiControl = DesktopPrefs.aiControl(context),
        concurrent = DesktopPrefs.concurrent(context),
        mirror = DesktopPrefs.mirror(context),
        liveGate = LiveInterventionPrefs.enabled(context),
        pauseOnScreenOff = ScreenUsePrefs.pauseOnScreenOff(context),
    )

    /**
     * [T-desktop-session-grant] Oturumluk geçici izin: yalnız bellekde durur,
     * oturum sonunda [clearSession] ile silinir; kalıcı prefs'e yazılmaz.
     */
    private val sessionGrants: MutableSet<String> =
        java.util.Collections.synchronizedSet(HashSet<String>())

    fun grantForSession(sessionId: String) { sessionGrants.add(sessionId) }

    fun clearSession(sessionId: String) { sessionGrants.remove(sessionId) }

    fun clearAllSessions() { sessionGrants.clear() }

    fun sessionGrant(sessionId: String?): Boolean =
        !sessionId.isNullOrBlank() && sessionGrants.contains(sessionId)

    fun canAiView(context: Context): Boolean = state(context).canAiView
    fun canAiControl(context: Context): Boolean = state(context).canAiControl

    /** [T-desktop-session-grant] Oturum verildiyse prefs kapalıyken de AI görebilir. */
    fun canAiView(context: Context, sessionId: String?): Boolean =
        canAiView(context) || sessionGrant(sessionId)

    fun canAiControl(context: Context, sessionId: String?): Boolean =
        canAiControl(context) || sessionGrant(sessionId)
    fun canConcurrent(context: Context): Boolean = DesktopPrefs.concurrent(context)

    /** Global canlı ekran kapısını da aç/kapat (aynı tercih dosyasına yazar). */
    fun setLiveGate(context: Context, on: Boolean) = LiveInterventionPrefs.setEnabled(context, on)
}
