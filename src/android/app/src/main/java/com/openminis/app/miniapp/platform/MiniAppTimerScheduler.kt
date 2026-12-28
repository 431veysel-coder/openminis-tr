package com.openminis.app.miniapp.platform

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * [T-miniapp-platform] Uygulama içi zamanlayıcılar (`timer.after`, `timer.every`).
 *
 * Layout (Rhino) uygulamaları senkron çalıştığı için `setTimeout` yoktur; bunun
 * yerine buradaki zamanlayıcılar ateşlendiğinde uygulamanın `onTimer(id)`
 * kancası çağrılır (kanca yoksa olay veri yoluna `topic="timer"` olarak düşer).
 * Web uygulamaları JS `setTimeout/setInterval` kullanır; `timer.*` orada da
 * çalışır ve aynı kancayı tetikler.
 *
 * Sınırlar: uygulama başına en fazla [MAX_TIMERS] zamanlayıcı, en küçük aralık
 * [MIN_MS]; `every` aralığı en az 5 sn. Uygulama kapatılınca ([cancelApp])
 * tüm zamanlayıcıları iptal edilir.
 */
object MiniAppTimerScheduler {
    private const val MAX_TIMERS = 32
    private const val MIN_MS = 250L
    private const val MIN_EVERY_MS = 5_000L

    private data class Timer(val id: String, val appId: String, val everyMs: Long, val runnable: Runnable)

    private val timers = ConcurrentHashMap<String, Timer>()
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    private fun key(appId: String, id: String) = "$appId/$id"

    @Synchronized
    fun after(context: Context, appId: String, id: String, ms: Long): Boolean {
        if (id.isBlank() || id.length > 64) throw IllegalArgumentException("timer id gerekli (<=64)")
        val delay = ms.coerceAtLeast(MIN_MS)
        cancel(context, appId, id)
        if (timers.keys.count { it.startsWith("$appId/") } >= MAX_TIMERS) throw IllegalArgumentException("zamanlayıcı sınırı aşıldı ($MAX_TIMERS)")
        val r = Runnable {
            timers.remove(key(appId, id))
            fire(context, appId, id)
        }
        timers[key(appId, id)] = Timer(id, appId, 0L, r)
        handler.postDelayed(r, delay)
        return true
    }

    @Synchronized
    fun every(context: Context, appId: String, id: String, ms: Long): Boolean {
        if (id.isBlank() || id.length > 64) throw IllegalArgumentException("timer id gerekli (<=64)")
        val period = ms.coerceAtLeast(MIN_EVERY_MS)
        cancel(context, appId, id)
        if (timers.keys.count { it.startsWith("$appId/") } >= MAX_TIMERS) throw IllegalArgumentException("zamanlayıcı sınırı aşıldı ($MAX_TIMERS)")
        lateinit var r: Runnable
        r = Runnable {
            if (!timers.containsKey(key(appId, id))) return@Runnable
            fire(context, appId, id)
            if (timers.containsKey(key(appId, id))) handler.postDelayed(r, period)
        }
        timers[key(appId, id)] = Timer(id, appId, period, r)
        handler.postDelayed(r, period)
        return true
    }

    @Synchronized
    fun cancel(context: Context, appId: String, id: String): Boolean {
        val t = timers.remove(key(appId, id)) ?: return false
        handler.removeCallbacks(t.runnable)
        return true
    }

    @Synchronized
    fun cancelApp(appId: String) {
        timers.keys.filter { it.startsWith("$appId/") }.forEach { k ->
            timers.remove(k)?.let { handler.removeCallbacks(it.runnable) }
        }
    }

    fun list(appId: String): List<JSONObject> =
        timers.values.filter { it.appId == appId }.map {
            JSONObject().put("id", it.id).put("everyMs", it.everyMs)
        }

    private fun fire(context: Context, appId: String, id: String) {
        MiniAppAudit.record(context, appId, "timer", id)
        val host = MiniAppRuntimeHost.host(appId)
        if (host != null && host.hasFunction("onTimer")) {
            host.hook("onTimer", id)
            host.lastError?.let { MiniAppAudit.onCrash(context, appId, "timer: $it") }
        } else {
            MiniAppEventBus.publish(
                context, appId, "timer",
                JSONObject().put("id", id).toString(), to = appId,
            )
        }
    }

    internal fun resetForTest() {
        timers.values.forEach { handler.removeCallbacks(it.runnable) }
        timers.clear()
    }
}
