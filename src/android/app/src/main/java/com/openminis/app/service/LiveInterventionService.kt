package com.openminis.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.openminis.app.R
import com.openminis.app.screenuse.live.LiveInterventionEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * [T-live-intervention-fgs] Canlı müdahale oturumu için ön plan servisi.
 *
 * Neden: oturum mikrofonu dinlerken kullanıcı başka uygulamaya geçebilir.
 * Android 11+ arka planda mikrofon erişimini kısıtlar; `foregroundServiceType="microphone"`
 * olan bir FGS bu kısıtı kaldırır ve ekranda kalıcı bir bildirimle:
 *   1) kullanıcıya "ekran + mikrofon paylaşılıyor" göstergesini verir,
 *   2) tek dokunuşla bitirmesini sağlar (ACTION_STOP).
 * Servis, motordan bağımsız olarak yaşamaz: motor durunca ACTION_STOP ile kapanır.
 */
class LiveInterventionService : Service() {

    companion object {
        const val ACTION_START = "com.openminis.app.live.START"
        const val ACTION_STOP = "com.openminis.app.live.STOP"
        private const val CHANNEL_ID = "live_intervention"
        private const val NOTIFICATION_ID = 0x1A7F
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var ticker: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                LiveInterventionEngine.stop()
                shutdown()
                return START_NOT_STICKY
            }
            else -> {
                if (!enterForeground()) return START_NOT_STICKY
                ticker?.cancel()
                ticker = scope.launch {
                    while (isActive) {
                        if (!LiveInterventionEngine.isRunning()) {
                            shutdown()
                            break
                        }
                        // Aşama değişince (LISTENING/SLEEPING/DEGRADED) bildirimi tazele.
                        runCatching {
                            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                            mgr.notify(NOTIFICATION_ID, buildNotification())
                        }
                        delay(2_000)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    /** startForeground() 5 sn içinde çağrılmalı; başarısız olursa servisi kapatıp çökme önlenir. */
    private fun enterForeground(): Boolean {
        val n = buildNotification()
        return try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, n, type)
            true
        } catch (e: Exception) {
            // Mikrofon izni yok/reddedildi: tip doğrulaması SecurityException atar.
            runCatching { stopSelf() }
            false
        }
    }

    private fun shutdown() {
        ticker?.cancel()
        ticker = null
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        ticker?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.live_v2_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.live_v2_channel_desc)
                setShowBadge(false)
            }
            mgr.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val s = LiveInterventionEngine.status.value
        val detail = getString(
            if (s.voiceInput) R.string.live_v2_notification_detail
            else R.string.live_v2_notification_detail_observer,
            s.model.ifBlank { "?" },
            s.phase.name,
        )
        val stopPi = PendingIntent.getService(
            this,
            0,
            Intent(this, LiveInterventionService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openPi = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 1, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_status)
            .setContentTitle(getString(R.string.live_v2_notification_title))
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.live_v2_notification_stop), stopPi)
        if (openPi != null) b.setContentIntent(openPi)
        return b.build()
    }
}
