package com.openminis.app.screenuse.live

import android.content.Context
import com.openminis.app.screenuse.LiveScreenSession
import com.openminis.app.screenuse.ScreenUseController

/**
 * [T-canli-ekran-00-guvenlik] Canlı ekran **tek kapı**.
 *
 * 0.1 kararı: `live_intervention` oturumu için hem `live_screen` hem
 * `live_intervention` anahtarı, `consent_v1` onayı ve duraklatma durumu tek
 * yerde denetlenir. `LiveInterventionEngine.start` yalnız buradan geçer;
 * "iki anahtar ayrı ayrı kontrol edilsin" kodu kopyalanmaz.
 */
object LiveGate {

    data class Verdict(val allowed: Boolean, val reason: String? = null)

    /** Oturum açılabilir mi? İzin duvarının tamamı burada. */
    fun canStart(ctx: Context): Verdict {
        if (!LiveScreenSession.hasConsent(ctx)) {
            return Verdict(
                false,
                "Kullanıcı canlı ekran paylaşımını henüz onaylamadı. Ayarlar → Arka plan → 'Canlı ekran' " +
                    "veya 'Canlı müdahale' anahtarını onayladıktan sonra tekrar dene.",
            )
        }
        if (!LiveScreenSession.userEnabled(ctx)) {
            return Verdict(
                false,
                "'Canlı ekran' anahtarı kapalı. Ayarlar → Arka plan → 'Canlı ekran' anahtarını aç.",
            )
        }
        if (!LiveInterventionPrefs.enabled(ctx)) {
            return Verdict(
                false,
                "Canlı müdahale kapalı. Ayarlar → Arka plan → 'Canlı müdahale' anahtarını aç (ya da açıp tekrar dene).",
            )
        }
        if (ScreenUseController.isBlocked()) {
            return Verdict(false, "Ekran kullanımı duraklatıldı: ${ScreenUseController.blockedMessage()}")
        }
        return Verdict(true)
    }

    /** Oturum sırasında eylem araçları çalışabilir mi? (kapı: oturum açık + pause yok) */
    fun canAct(ctx: Context): Verdict {
        if (!LiveInterventionEngine.isRunning()) {
            return Verdict(false, "canlı oturum açık değil (live_intervention action=start)")
        }
        if (LiveScreenSession.isActive().not()) {
            return Verdict(false, "canlı ekran oturumu kapalı (TTL doldu olabilir)")
        }
        if (ScreenUseController.isBlocked()) {
            return Verdict(false, "duraklatıldı: ${ScreenUseController.blockedMessage()}")
        }
        return Verdict(true)
    }
}
