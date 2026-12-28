package com.openminis.app.miniapp.platform

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * [T-miniapp-platform] Yaşam döngüsü yöneticisi — layout uygulamalarının
 * Rhino host'unu açar/kapatır ve kancaları çağırır.
 *
 * Kancalar: onInstall (ilk kurulumda), onUpdate(oldVersionCode) (güncelleme),
 * onStart → onResume → [onPause → onResume] → onStop → onDispose,
 * onUninstall (silmeden önce). Migration'lar versionCode sırasıyla onStart'tan
 * önce koşar.
 */
object MiniAppRuntimeHost {

    private val hosts = ConcurrentHashMap<String, MiniAppRhinoHost>()

    @Synchronized
    fun open(context: Context, appId: String): MiniAppRhinoHost? {
        val rec = MiniAppPlatformStore.get(context, appId) ?: return null
        if (!rec.enabled || rec.suspended) return null
        hosts[appId]?.let { return it }
        MiniAppAudit.onLaunch(context, appId)
        val t0 = System.currentTimeMillis()
        val host = MiniAppRhinoHost(context, appId, call = { method, args ->
            MiniAppBridgeV2.dispatch(context, appId, method, args)
        })
        if (!host.loadEntry()) {
            MiniAppAudit.onCrash(context, appId, host.lastError ?: "main.js yüklenemedi")
            host.close()
            return null
        }
        // migration'lar
        val pending = MiniAppPlatformStore.pendingMigrations(context, appId)
        if (pending.isNotEmpty()) {
            for ((ver, code) in pending) {
                host.eval("(function(){\n$code\n})()", "migration-$ver.js")
            }
            MiniAppPlatformStore.markMigrated(context, appId, pending.last().first)
        }
        host.hook("onStart")
        host.hook("onResume")
        MiniAppAudit.onStarted(context, appId, System.currentTimeMillis() - t0)
        hosts[appId] = host
        return host
    }

    fun host(appId: String): MiniAppRhinoHost? = hosts[appId]

    /** Compose etkileşimi → JS `onAction(id, value)`. */
    fun dispatchAction(context: Context, appId: String, id: String, value: Any?) {
        val h = hosts[appId] ?: open(context, appId) ?: return
        if (!h.hasFunction("onAction")) {
            // kanca yoksa olay veri yoluna düş
            MiniAppEventBus.publish(context, appId, "ui.action", JSONObject().put("id", id).put("value", value?.toString() ?: "").toString())
            return
        }
        h.hook("onAction", id, value?.toString() ?: "")
        h.lastError?.let { MiniAppAudit.onCrash(context, appId, it) }
    }

    fun pause(context: Context, appId: String) {
        hosts[appId]?.hook("onPause")
    }

    fun resume(context: Context, appId: String) {
        val h = hosts[appId]
        if (h != null) h.hook("onResume") else open(context, appId)
    }

    @Synchronized
    fun close(context: Context, appId: String) {
        val h = hosts.remove(appId) ?: return
        h.hook("onStop")
        h.hook("onDispose")
        h.lastError?.let { MiniAppAudit.onCrash(context, appId, it) }
        h.close()
    }

    /** Kurulum kancası — kurulumdan sonra bir kez. */
    fun installHook(context: Context, appId: String) {
        val h = MiniAppRhinoHost(context, appId, call = { method, args -> MiniAppBridgeV2.dispatch(context, appId, method, args) })
        try {
            if (h.loadEntry()) h.hook("onInstall")
        } finally { h.close() }
    }

    fun updateHook(context: Context, appId: String, oldVersionCode: Int) {
        val h = MiniAppRhinoHost(context, appId, call = { method, args -> MiniAppBridgeV2.dispatch(context, appId, method, args) })
        try {
            if (h.loadEntry()) h.hook("onUpdate", oldVersionCode.toString())
        } finally { h.close() }
    }

    fun uninstallHook(context: Context, appId: String) {
        val h = MiniAppRhinoHost(context, appId, call = { method, args -> MiniAppBridgeV2.dispatch(context, appId, method, args) })
        try {
            if (h.loadEntry()) h.hook("onUninstall")
        } finally { h.close() }
    }

    /** Arka plan tetiklemesi: main.js'i ayrı headless host'ta koşup `onBackground()` çağırır. */
    fun runBackgroundTick(context: Context, appId: String) {
        MiniAppBackgroundRuntime.tick(context, appId)
    }

    fun closeAll() {
        for (id in hosts.keys.toList()) hosts.remove(id)?.close()
    }
}
