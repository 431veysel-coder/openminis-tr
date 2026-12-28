package com.openminis.app.miniapp.platform

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * [T-miniapp-platform] MiniApp'in kurduğu tek seferlik hatırlatıcı.
 * AlarmManager → [MiniAppAlarmReceiver] → bildirim.
 */
object MiniAppAlarmScheduler {
    const val EXTRA_APP = "miniapp_id"
    const val EXTRA_LABEL = "miniapp_label"
    const val CHANNEL = "miniapp_alarms"

    fun schedule(context: Context, appId: String, label: String, delayMs: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context.applicationContext, MiniAppAlarmReceiver::class.java).apply {
            putExtra(EXTRA_APP, appId)
            putExtra(EXTRA_LABEL, label)
        }
        val pi = PendingIntent.getBroadcast(
            context.applicationContext,
            (appId + label).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val at = System.currentTimeMillis() + delayMs
        if (Build.VERSION.SDK_INT >= 23) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setExact(AlarmManager.RTC_WAKEUP, at, pi)
    }
}

class MiniAppAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appId = intent.getStringExtra(MiniAppAlarmScheduler.EXTRA_APP) ?: return
        val label = intent.getStringExtra(MiniAppAlarmScheduler.EXTRA_LABEL) ?: appId
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(
                MiniAppAlarmScheduler.CHANNEL, "MiniApp hatırlatıcıları", NotificationManager.IMPORTANCE_HIGH))
        }
        val b = if (Build.VERSION.SDK_INT >= 26)
            android.app.Notification.Builder(context, MiniAppAlarmScheduler.CHANNEL)
        else @Suppress("DEPRECATION") android.app.Notification.Builder(context)
        val n = b.setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(label.take(80))
            .setContentText("MiniApp hatırlatıcısı: $appId")
            .setAutoCancel(true).build()
        runCatching { nm.notify(appId.hashCode() + label.hashCode(), n) }
    }
}
