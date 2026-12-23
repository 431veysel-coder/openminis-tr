package com.openminis.app.service

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.openminis.app.logging.AppLogger
import com.openminis.app.scheduled.ScheduledTaskManager
import java.io.File

/**
 * [T-turn-resilience] Aktif tur günlüğü — "uygulama arka planda kendini
 * kapatıp açıyor" şikâyetinin izlenebilir ve toparlanabilir olması için.
 *
 * [SessionActivityTracker.setActive] her ajan turunun başında, `setInactive`
 * bitişinde buraya bir satır yazar:
 *   `filesDir/logs/active-turns.json`   →  `<sessionId>\t<startedAtMs>` / satır
 *
 * Süreç turun ortasında ölürse (OOM, sistem kill, FGS timeout, çökme) dosya
 * temizlenmeden kalır. Sonraki [notifyLeftovers] çağrısı bunu fark eder ve
 * kullanıcıya "yarım kalan görev" bildirimi verir (dokununca sohbetin
 * kendisine gider) — böylece kullanıcı turun düştüğünü/görevin yarım
 * kaldığını sessiz kaybolmadan görür ve `Devam et` ile sürdürebilir.
 *
 * Kalıcılık: 12 saatten eski kayıtlar bayat sayılır ve dikkate alınmaz.
 */
object ActiveTurnJournal {

    private const val TAG = "ActiveTurnJournal"
    private const val FILE_NAME = "active-turns.json"

    /** Bu yaştan eski kayıtlar bayat (eski çökme artığı) sayılır. */
    const val STALE_AFTER_MS = 12 * 60 * 60 * 1000L

    private val lock = Any()

    private fun file(context: Context): File =
        File(context.applicationContext.filesDir, "logs/$FILE_NAME")

    private fun read(context: Context): LinkedHashMap<String, Long> {
        val f = file(context)
        val out = LinkedHashMap<String, Long>()
        if (!f.isFile) return out
        runCatching {
            for (line in f.readLines()) {
                if (line.isBlank()) continue
                val i = line.lastIndexOf('\t')
                if (i <= 0) continue
                val ts = line.substring(i + 1).toLongOrNull() ?: continue
                out[line.substring(0, i)] = ts
            }
        }.onFailure { AppLogger.warning(TAG, "read failed: ${it.message}") }
        return out
    }

    private fun write(context: Context, map: Map<String, Long>) {
        runCatching {
            val f = file(context)
            f.parentFile?.mkdirs()
            val text = if (map.isEmpty()) "" else map.entries.joinToString("\n") { "${it.key}\t${it.value}" } + "\n"
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.writeText(text)
                tmp.delete()
            }
        }.onFailure { AppLogger.warning(TAG, "write failed: ${it.message}") }
    }

    /** Bir tur başladı: oturum kaydını aç. */
    fun markActive(context: Context?, sessionId: String, nowMs: Long = System.currentTimeMillis()) {
        if (context == null || sessionId.isBlank()) return
        synchronized(lock) {
            runCatching {
                val next = read(context)
                next[sessionId] = nowMs
                write(context, next)
            }
        }
    }

    /** Tur bitti: oturum kaydını sil. */
    fun markInactive(context: Context?, sessionId: String) {
        if (context == null || sessionId.isBlank()) return
        synchronized(lock) {
            runCatching {
                val next = read(context)
                if (next.remove(sessionId) != null) write(context, next)
                else if (file(context).isFile && next.isEmpty()) file(context).delete()
            }
        }
    }

    /**
     * Hâlâ "aktif" görünen oturumlar — yani son süreçte tur bitmeden ölenler.
     * [nowMs] verilmediğinde şimdiki zaman; 12 saatten eski kayıtlar elenir.
     */
    fun leftover(context: Context, nowMs: Long = System.currentTimeMillis()): Map<String, Long> {
        synchronized(lock) {
            return read(context).filterValues { nowMs - it <= STALE_AFTER_MS }
        }
    }

    /** Günlüğü tamamen temizle. */
    fun clear(context: Context) {
        synchronized(lock) { runCatching { file(context).delete() } }
    }

    /**
     * Yarım kalan turlar için bildirim verir; günlüğü temizler.
     * @return bildirim verilen oturum sayısı.
     */
    fun notifyLeftovers(context: Context, nowMs: Long = System.currentTimeMillis()): Int {
        val app = context.applicationContext
        val left = leftover(app, nowMs)
        if (left.isEmpty()) {
            clear(app)
            return 0
        }
        for ((sessionId, startedAt) in left) {
            postInterruptedNotification(app, sessionId, startedAt, nowMs)
        }
        clear(app)
        return left.size
    }

    private fun postInterruptedNotification(app: Context, sessionId: String, startedAt: Long, nowMs: Long) {
        runCatching {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            // Kanal (ScheduledTaskManager.CHANNEL_ID) henüz oluşturulmadıysa nin
            // O+ notify sessizce düşer; aynı kimlikle bir kez oluştur.
            if (nm.getNotificationChannel(ScheduledTaskManager.CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    android.app.NotificationChannel(
                        ScheduledTaskManager.CHANNEL_ID,
                        "Scheduled Tasks",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ),
                )
            }
            val title = app.getString(com.openminis.app.R.string.turn_interrupted_title)
            val minutes = ((nowMs - startedAt) / 60_000L).coerceAtLeast(1)
            val body = app.getString(com.openminis.app.R.string.turn_interrupted_body, minutes)
            val open = Intent(Intent.ACTION_VIEW, Uri.parse("minis://session/$sessionId")).apply {
                setPackage(app.packageName)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pi = PendingIntent.getActivity(
                app,
                sessionId.hashCode(),
                open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val builder = NotificationCompat.Builder(app, ScheduledTaskManager.CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_recent_history)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(pi)
            nm.notify(("turn-interrupted-$sessionId").hashCode(), builder.build())
        }.onFailure { AppLogger.warning(TAG, "notify failed: ${it.message}") }
    }
}
