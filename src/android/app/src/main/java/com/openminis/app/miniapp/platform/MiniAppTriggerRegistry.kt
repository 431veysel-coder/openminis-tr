package com.openminis.app.miniapp.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build

/**
 * [T-miniapp-platform] Olay tabanlı arka plan tetikleyicileri.
 *
 * Manifest `backgroundTriggers` (ör. `["screen.on", "power.connected", "boot"]`)
 * olan ve `background` izni onaylı uygulamalar, sistem yayını geldiğinde
 * `onBackground(trigger)` kancasını headless Rhino'da koşar. Periyodik
 * AlarmManager yolundan ([MiniAppBackgroundScheduler]) bağımsızdır; ikisi birlikte
 * kullanılabilir.
 *
 * Kayıt `MiniAppPlatformBoot.ensure` içinde yapılır (uygulama süreci ayakta
 * olduğu sürece). Manifest-declared `BOOT_COMPLETED` alıcısı ayrıca
 * [MiniAppTriggerBootReceiver] ile süreç ölüyken de tetiği işler.
 */
object MiniAppTriggerRegistry {

    @Volatile private var installed = false

    /** Sistem olayı → tetikleyici anahtarı. */
    private val ACTIONS = mapOf(
        Intent.ACTION_SCREEN_ON to "screen.on",
        Intent.ACTION_SCREEN_OFF to "screen.off",
        Intent.ACTION_POWER_CONNECTED to "power.connected",
        Intent.ACTION_POWER_DISCONNECTED to "power.disconnected",
        Intent.ACTION_TIME_TICK to "time.tick",
        Intent.ACTION_BOOT_COMPLETED to "boot",
        "android.net.conn.CONNECTIVITY_CHANGE" to "network.change",
    )

    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val a = intent?.action ?: return
                val trigger = ACTIONS[a] ?: return
                dispatch(context, trigger)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_TIME_TICK)
            addAction("android.net.conn.CONNECTIVITY_CHANGE")
        }
        runCatching { app.registerReceiver(r, filter) }
    }

    /** Bir tetikleyiciyi bu uygulamalara dağıt (test/ajan da çağırabilir). */
    fun dispatch(context: Context, trigger: String) {
        if (trigger !in MiniAppManifest.TRIGGERS) return
        val apps = runCatching { MiniAppPlatformStore.all(context) }.getOrDefault(emptyList())
        for (rec in apps) {
            val m = rec.manifest
            if (!m.background || trigger !in m.backgroundTriggers) continue
            if (!rec.enabled || rec.suspended) continue
            if (!MiniAppPermissionStore.isGranted(context, m.id, "background")) continue
            runCatching { MiniAppRuntimeHost.runBackgroundTick(context, m.id, trigger) }
        }
    }

    /** Boot / manifest alıcısı için: tetikleyiciye sahip uygulama var mı? */
    fun hasAppsFor(context: Context, trigger: String): Boolean =
        runCatching { MiniAppPlatformStore.all(context) }.getOrDefault(emptyList())
            .any { it.manifest.background && trigger in it.manifest.backgroundTriggers }

    internal fun resetForTest() { installed = false }
}

/** Manifest'te bildirilen önyükleme alıcısı — süreç yokken boot tetiğini işler. */
class MiniAppTriggerBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        runCatching { MiniAppPlatformBoot.ensure(context) }
        MiniAppTriggerRegistry.dispatch(context, "boot")
        if (Build.VERSION.SDK_INT >= 26) MiniAppTriggerRegistry.install(context)
    }
}

/** [T-miniapp-platform] Platform açılış kancası: çökme işareti kurtarma + tetikleyici kaydı. */
object MiniAppPlatformBoot {
    @Volatile private var done = false

    fun ensure(context: Context) {
        if (done) return
        done = true
        // [T-miniapp-v2-migration] Depolama şeması göçü (idempotent, şema ≥ 2 ise no-op).
        runCatching { MiniAppMigration.migrateIfNeeded(context) }
        runCatching { MiniAppRuntimeHost.recoverCrashedSessions(context) }
        runCatching { MiniAppTriggerRegistry.install(context) }
    }

    internal fun resetForTest() { done = false }
}
