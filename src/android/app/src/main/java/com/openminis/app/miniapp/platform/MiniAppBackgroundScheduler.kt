package com.openminis.app.miniapp.platform

import android.app.AlarmManager
import com.openminis.app.miniapp.MiniAppStorage
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject

/**
 * [T-miniapp-platform] Arka plan görevleri (WorkManager bağımlılığı olmadan).
 *
 * Manifest `background: true` + `background` izni olan uygulamalar
 * `minis.background.start(minutes)` çağırarak periyodik tetikleme kurar.
 * AlarmManager, [MiniAppBackgroundReceiver]'ı çağırır; alıcı uygulamanın
 * `main.js`'ini headless Rhino'da yükleyip `onBackground()` kancasını çalıştırır
 * (talimat sınırı ile; uzun döngü kesilir) ve `data/` / storage üzerinden
 * durum güncellemesi yapabilir. Sonraki tetikleme kurulur.
 */
object MiniAppBackgroundScheduler {
    private const val PREFS = "miniapp_background"
    const val EXTRA_APP = "miniapp_bg_app"

    /** [T-miniapp-bg-bounds] AlarmManager timing is minute-granular and Doze
     * batches wakeups, so anything under 15 minutes only burns battery; a
     * zero/negative value used to arm an alarm at `now` and re-arm itself in a
     * tight loop. 24 hours is the ceiling. */
    const val MIN_INTERVAL_MINUTES = 15
    const val MAX_INTERVAL_MINUTES = 1440

    /** [T-miniapp-bg-budget] Per-app daily tick budget. Exceeding it skips
     * the tick (the chain keeps its schedule) and records an audit entry. */
    const val MAX_TICKS_PER_DAY = 24

    /** Pure: is this a legal interval at all? */
    fun isValidInterval(minutes: Int): Boolean =
        minutes in MIN_INTERVAL_MINUTES..MAX_INTERVAL_MINUTES

    /** Pure: clamp a requested interval into the legal band. */
    fun clampInterval(minutes: Int): Int =
        minutes.coerceIn(MIN_INTERVAL_MINUTES, MAX_INTERVAL_MINUTES)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun intervalMinutes(context: Context, appId: String): Int = prefs(context).getInt(appId, 0)

    fun start(context: Context, appId: String, minutes: Int) {
        val safe = clampInterval(minutes)
        prefs(context).edit().putInt(appId, safe).apply()
        arm(context, appId, safe)
    }

    fun stop(context: Context, appId: String) {
        prefs(context).edit().remove(appId).apply()
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        am.cancel(pending(context, appId))
    }

    fun isRunning(context: Context, appId: String): Boolean = intervalMinutes(context, appId) > 0

    private fun pending(context: Context, appId: String): PendingIntent {
        val intent = Intent(context.applicationContext, MiniAppBackgroundReceiver::class.java).apply {
            putExtra(EXTRA_APP, appId)
        }
        return PendingIntent.getBroadcast(
            context.applicationContext, ("bg-" + appId).hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    internal fun arm(context: Context, appId: String, minutes: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        // A non-positive value would arm at `now`; clamp so a bad caller can
        // never create a self-retriggering alarm chain.
        val safe = clampInterval(minutes)
        val at = System.currentTimeMillis() + safe * 60_000L
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(context, appId))
        }
    }

    /** [T-miniapp-bg-budget] Count one tick for today; false when the daily
     * budget is spent. Pure counter in the same prefs file (day key + count). */
    internal fun consumeDailyTick(context: Context, appId: String, dayKey: String): Boolean {
        val p = prefs(context)
        val key = "ticks:$appId"
        val stored = p.getString(key, null).orEmpty()
        val sep = stored.indexOf('|')
        val sameDay = sep > 0 && stored.substring(0, sep) == dayKey
        val count = if (sameDay) stored.substring(sep + 1).toIntOrNull() ?: 0 else 0
        if (count >= MAX_TICKS_PER_DAY) return false
        p.edit().putString(key, "$dayKey|${count + 1}").apply()
        return true
    }

    /** Test/ajan için: tüm etkin arka plan kayıtlarını bırak. */
    fun forget(context: Context, appId: String) = stop(context, appId)

    internal fun resetForTest(context: Context) = prefs(context).edit().clear().commit()
}

class MiniAppBackgroundReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appId = intent.getStringExtra(MiniAppBackgroundScheduler.EXTRA_APP) ?: return
        val minutes = MiniAppBackgroundScheduler.intervalMinutes(context, appId)
        if (minutes <= 0) return
        try {
            val manifest = MiniAppPlatformStore.manifest(context, appId)
            val record = MiniAppPlatformStore.get(context, appId)
            val permitted = manifest?.background == true &&
                MiniAppPermissionStore.isGranted(context, appId, "background") &&
                record?.enabled != false && record?.suspended != true
            if (!permitted) {
                MiniAppBackgroundScheduler.stop(context, appId)
                return
            }
            val dayKey = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                .format(java.util.Date())
            if (!MiniAppBackgroundScheduler.consumeDailyTick(context, appId, dayKey)) {
                MiniAppAudit.record(context, appId, "background", "günlük tetik bütçesi aşıldı")
                return
            }
            MiniAppRuntimeHost.runBackgroundTick(context, appId)
        } finally {
            MiniAppBackgroundScheduler.arm(context, appId, minutes)
        }
    }
}

/** [T-miniapp-platform] Arka plan kancası + veri senkronizasyon yardımcıları. */
object MiniAppBackgroundRuntime {
    /** main.js'i yükler ve `onBackground(trigger?)` kancasını çağırır (headless). */
    fun tick(context: Context, appId: String, trigger: String? = null) {
        val host = MiniAppRhinoHost(context, appId, call = { method, args ->
            MiniAppBridgeV2.dispatch(context, appId, method, args)
        })
        try {
            if (!host.loadEntry()) {
                MiniAppAudit.onCrash(context, appId, "arka plan: main.js yüklenemedi")
                return
            }
            if (!host.hasFunction("onBackground")) return
            if (trigger != null) host.hook("onBackground", trigger) else host.hook("onBackground")
            host.lastError?.let { MiniAppAudit.onCrash(context, appId, "arka plan: $it") }
            MiniAppAudit.record(context, appId, "background", "onBackground koştu" + (trigger?.let { " ($it)" } ?: ""))
        } finally {
            host.close()
        }
    }

    /** İsteğe bağlı cihazlar arası veri dışa aktarımı (kullanıcı onayıyla). */
    fun exportData(context: Context, appId: String): JSONObject {
        val out = JSONObject().put("id", appId).put("exportedAt", System.currentTimeMillis())
        val files = JSONObject()
        val dataDir = MiniAppStorage.dataDir(context, appId)
        val cap = MiniAppQuota.of(context, appId).fileBytes
        dataDir.walkTopDown().filter { it.isFile && it.length() <= cap }.forEach { f ->
            val rel = "data/" + f.relativeTo(dataDir).path.replace('\\', '/')
            files.put(rel, f.readText())
        }
        out.put("files", files)
        return out
    }

    fun importData(context: Context, appId: String, bundle: JSONObject): Int {
        val files = bundle.optJSONObject("files") ?: return 0
        var n = 0
        files.keys().forEach { rel ->
            if (rel.startsWith("data/") && !rel.contains("..")) {
                if (MiniAppStorage.write(context, appId, rel, files.optString(rel)) != null) n++
            }
        }
        if (n > 0) MiniAppAudit.record(context, appId, "sync", "veri içe alındı: $n dosya")
        return n
    }
}
