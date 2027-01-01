package com.openminis.app.screenuse.live

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.openminis.app.screenuse.LiveScreenSession
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-canli-ekran-09-faz3-kalan] Zamanlanmış canlı oturum.
 *
 * "Her sabah 09:00'da 5 dakikalık canlı oturum aç" gibi istekler: saat + süre
 * + tekrar (bir kez / her gün / hafta içi) kaydı saklanır, AlarmManager ile
 * kurulur; alarm gelince [LiveScheduleReceiver] kapıyı (LiveGate) kontrol edip
 * oturumu açar. Kullanıcı anahtarları kapalıysa ya da izin yoksa oturum
 * açılmaz (izin duvarı asla atlanmaz).
 *
 * Saf karar [nextDueMs] JVM testinde doğrulanır; alarm/Receiver Android tarafıdır.
 */
object LiveSchedule {

    private const val PREFS = "live_schedule_prefs"
    private const val KEY = "entries"

    enum class Repeat { ONCE, DAILY, WEEKDAYS }

    data class Entry(
        val id: String,
        val label: String,
        val hour: Int,
        val minute: Int,
        val repeat: Repeat,
        val ttlSec: Int,
        val enabled: Boolean = true,
        val lastFiredAtMs: Long = 0L,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("id", id).put("label", label).put("hour", hour).put("minute", minute)
            .put("repeat", repeat.name).put("ttlSec", ttlSec)
            .put("enabled", enabled).put("lastFiredAtMs", lastFiredAtMs)

        companion object {
            fun fromJson(o: JSONObject): Entry = Entry(
                id = o.optString("id"),
                label = o.optString("label", "canlı oturum").ifBlank { "canlı oturum" },
                hour = o.optInt("hour", 9).coerceIn(0, 23),
                minute = o.optInt("minute", 0).coerceIn(0, 59),
                repeat = runCatching { Repeat.valueOf(o.optString("repeat", "DAILY")) }.getOrDefault(Repeat.DAILY),
                ttlSec = o.optInt("ttlSec", 300).coerceIn(LiveScreenSession.MIN_TTL_SEC, LiveScreenSession.MAX_TTL_SEC),
                enabled = o.optBoolean("enabled", true),
                lastFiredAtMs = o.optLong("lastFiredAtMs", 0L),
            )
        }
    }

    /**
     * [fromMs] sonrasındaki ilk tetikleme zamanı (epoch ms); ONCE için [fromMs]
     * geçmişse null (tek seferlik görev geçmişse tekrar kurulmaz).
     */
    fun nextDueMs(entry: Entry, fromMs: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Long? {
        if (!entry.enabled) return null
        val cal = java.util.Calendar.getInstance(zone)
        cal.timeInMillis = fromMs
        cal.set(java.util.Calendar.HOUR_OF_DAY, entry.hour)
        cal.set(java.util.Calendar.MINUTE, entry.minute)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        if (cal.timeInMillis <= fromMs) cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        when (entry.repeat) {
            Repeat.ONCE -> return cal.timeInMillis
            Repeat.DAILY -> return cal.timeInMillis
            Repeat.WEEKDAYS -> {
                // Pazar=1, Cumartesi=7; hafta içi = 2..6
                var guard = 0
                while (guard++ < 8) {
                    val dow = cal.get(java.util.Calendar.DAY_OF_WEEK)
                    if (dow in 2..6) return cal.timeInMillis
                    cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
                }
                return null
            }
        }
    }

    // ---- kalıcılık ----

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun list(ctx: Context): List<Entry> = runCatching {
        val raw = prefs(ctx).getString(KEY, null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { Entry.fromJson(it) } }
    }.getOrDefault(emptyList())

    private fun save(ctx: Context, entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { arr.put(it.toJson()) }
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
    }

    fun add(ctx: Context, entry: Entry): Entry {
        val all = list(ctx).filter { it.id != entry.id } + entry
        save(ctx, all)
        arm(ctx, entry)
        return entry
    }

    fun remove(ctx: Context, id: String): Boolean {
        val all = list(ctx)
        val next = all.filter { it.id != id }
        if (next.size == all.size) return false
        save(ctx, next)
        cancel(ctx, id)
        return true
    }

    fun nextDue(ctx: Context): Long? {
        val now = System.currentTimeMillis()
        return list(ctx).filter { it.enabled }
            .mapNotNull { nextDueMs(it, now) }
            .minOrNull()
    }

    // ---- alarm ----

    internal const val ACTION_FIRE = "com.openminis.app.live.SCHEDULE_FIRE"

    private fun pending(ctx: Context, id: String, mutable: Boolean = false): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (mutable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        val i = Intent(ctx, LiveScheduleReceiver::class.java).setAction(ACTION_FIRE).putExtra("id", id)
        return PendingIntent.getBroadcast(ctx, id.hashCode(), i, flags)
    }

    fun arm(ctx: Context, entry: Entry) {
        val due = nextDueMs(entry, System.currentTimeMillis()) ?: return
        val am = ctx.applicationContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, pending(ctx, entry.id))
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, pending(ctx, entry.id))
            }
        }
    }

    fun cancel(ctx: Context, id: String) {
        val am = ctx.applicationContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching { am.cancel(pending(ctx, id)) }
    }

    internal fun markFired(ctx: Context, id: String) {
        val all = list(ctx)
        val next = all.map { if (it.id == id) it.copy(lastFiredAtMs = System.currentTimeMillis()) else it }
        save(ctx, next)
    }
}

/**
 * Alarm geldiğinde: izin duvarı (LiveGate) açıksa canlı oturumu [ttlSec] ile açar.
 * Kapı kapalıysa hiçbir şey yapmaz (kullanıcı anahtarı asla atlanmaz).
 */
class LiveScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != LiveSchedule.ACTION_FIRE) return
        val id = intent.getStringExtra("id") ?: return
        val ctx = context.applicationContext
        val entry = LiveSchedule.list(ctx).firstOrNull { it.id == id } ?: return
        if (!entry.enabled) return
        LiveSchedule.markFired(ctx, id)
        val gate = LiveGate.canStart(ctx)
        if (!gate.allowed) {
            com.openminis.app.screenuse.LiveScreenMetrics.audit(
                ctx, "schedule-blocked", gate.reason?.take(120) ?: "izin yok",
            )
            return
        }
        // Oturumu aç (canlı müdahale motoru yoksa yalnız ekran oturumu + TTL).
        val out = runCatching { LiveInterventionEngine.start(ctx) }.getOrNull()
        if (out == null || !out.ok) {
            LiveScreenSession.start(ctx, entry.ttlSec, by = "schedule")
        }
        com.openminis.app.screenuse.LiveScreenMetrics.audit(ctx, "schedule-fire", entry.label.take(80))
        // Tekrarlıysa sonraki tetiklemeyi kur.
        if (entry.repeat != LiveSchedule.Repeat.ONCE) LiveSchedule.arm(ctx, entry)
    }
}
