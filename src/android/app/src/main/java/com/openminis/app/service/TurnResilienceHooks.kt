package com.openminis.app.service

import android.content.Context
import android.util.Log

/**
 * [T-turn-resilience] Uygulama yaşam döngüsündeki tur dayanıklılığı kancaları —
 * [com.openminis.app.MinisApp] satır tavanında olduğu için mantık burada.
 *
 * 1. [notifyLeftovers]: geçen süreçte tur bitmeden ölen oturumlar için
 *    "yarım kalan görev" bildirimi (dokununca sohbete gider).
 * 2. [onBackground]: kullanıcı arka plana çıkınca (UI_HIDDEN) tur hâlâ
 *    çalışıyorsa ön plan servisini yeniden doğrula; servis düşerse sistem
 *    süreci daha çabuk öldürür ve tur sessizce yarım kalır.
 */
object TurnResilienceHooks {

    private const val TAG = "TurnResilienceHooks"

    fun notifyLeftovers(context: Context) {
        runCatching { ActiveTurnJournal.notifyLeftovers(context) }
            .onFailure { Log.w(TAG, "turn journal notify failed: ${it.message}") }
        // [T-fleet-crash-recovery] Önceki süreçte yarım kalan ekip görevlerini
        // yeniden kuyruğa al (RUNNING → QUEUED) ve bekçi turunu çalıştır.
        runCatching { com.openminis.app.fleet.FleetRunner.recoverOnStartup(context) }
            .onFailure { Log.w(TAG, "fleet recovery failed: ${it.message}") }
        // [T-fleet-auto-driver] Ekip kuyrugu kendi kendine islesin.
        runCatching { com.openminis.app.fleet.FleetAutoDriver.start(context) }
            .onFailure { Log.w(TAG, "fleet auto driver failed: ${it.message}") }
    }

    fun onBackground(context: Context) {
        // [T-turn-resilience] Headless turlar (zamanlanmış / ekip) aktif oturum
        // listesine girmez; günlükten de bak — çalışan bir tur varsa FGS'i koru.
        val hasHeadlessTurn = ActiveTurnJournal.leftover(context).isNotEmpty()
        if (SessionActivityTracker.activeSessions.value.isEmpty() && !hasHeadlessTurn) return
        runCatching {
            if (!AgentForegroundService.isRunning) AgentForegroundService.startService(context)
        }.onFailure { Log.w(TAG, "FGS re-assert failed: ${it.message}") }
    }
}
