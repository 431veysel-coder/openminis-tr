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

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun intervalMinutes(context: Context, appId: String): Int = prefs(context).getInt(appId, 0)

    fun start(context: Context, appId: String, minutes: Int) {
        prefs(context).edit().putInt(appId, minutes).apply()
        arm(context, appId, minutes)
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
        val at = System.currentTimeMillis() + minutes * 60_000L
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(context, appId))
        }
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
<<<<<<< HEAD
        val cap = MiniAppQuota.of(context, appId).fileBytes
        dataDir.walkTopDown().filter { it.isFile && it.length() <= cap }.forEach { f ->
=======
        dataDir.walkTopDown().filter { it.isFile && it.length() <= 512 * 1024 }.forEach { f ->
>>>>>>> origin/main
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
