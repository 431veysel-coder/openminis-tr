package com.openminis.app.miniapp.platform

import android.content.Context
import com.openminis.app.miniapp.MiniAppStorage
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

    /** Uygulama başına son açılış hatası (ekran bunu kullanıcıya gösterir). */
    private val openErrors = ConcurrentHashMap<String, String>()

    fun lastOpenError(appId: String): String? = openErrors[appId]

    /** Çökme döngüsü: 60 sn içinde [CRASH_LOOP_THRESHOLD] çökme → otomatik yeniden başlatma durur. */
    const val CRASH_LOOP_THRESHOLD = 3

    /** Çökme döngüsü kilidi: kilit anındaki kod damgası (dosya boyu + mtime). */
    private val loopStamps = ConcurrentHashMap<String, String>()

    private fun codeStamp(context: Context, appId: String): String {
        val root = MiniAppStorage.appDir(context, appId)
        // Hem v2 (`code/`) hem v1 (kök) kopyası damgaya girer: kullanıcı hangisini
        // düzeltirse düzelt, kilit açılır.
        return listOf(java.io.File(root, "code/main.js"), java.io.File(root, "main.js"))
            .filter { it.isFile }
            .joinToString("|") { "${it.length()}:${it.lastModified()}" }
            .ifEmpty { "yok" }
    }

    @Synchronized
    fun open(context: Context, appId: String): MiniAppRhinoHost? {
        val rec = MiniAppPlatformStore.get(context, appId) ?: return null
        if (!rec.enabled || rec.suspended) return null
        hosts[appId]?.let { return it }
        // Stale marker (bu süreçte açık değil ama dosya duruyor) → süreç ölümü çökmesi.
        if (appId !in runningInProcess && crashMarker(context, appId).isFile) {
            MiniAppAudit.onCrash(context, appId, "önceki oturum düzgün kapanmadan sona erdi (süreç ölümü)")
            runCatching { crashMarker(context, appId).delete() }
        }
        var lastErr: String? = null
        // İlk deneme + çökme sonrası bir otomatik yeniden başlatma.
        for (attempt in 0 until 2) {
            val t0 = System.currentTimeMillis()
            val host = MiniAppRhinoHost(context, appId, call = { method, args ->
                MiniAppBridgeV2.dispatch(context, appId, method, args)
            })
            if (host.loadEntry()) {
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
                if (host.lastError == null) {
                    MiniAppAudit.onLaunch(context, appId)
                    MiniAppAudit.onStarted(context, appId, System.currentTimeMillis() - t0)
                    openErrors.remove(appId)
                    hosts[appId] = host
                    runningInProcess.add(appId)
                    runCatching { crashMarker(context, appId).writeText(System.currentTimeMillis().toString()) }
                    return host
                }
                lastErr = host.lastError
                host.close()
            } else {
                lastErr = host.lastError ?: "main.js yüklenemedi"
                host.close()
            }
            MiniAppAudit.onCrash(context, appId, lastErr ?: "bilinmeyen hata")
            if (attempt == 0 && MiniAppAudit.recentCrashCount(context, appId) >= CRASH_LOOP_THRESHOLD) {
                val cur = codeStamp(context, appId)
                val locked = loopStamps[appId]
                if (locked != null && locked != cur) {
                    // Kod değişmiş: kullanıcı uygulamayı düzeltmiş olabilir → kilit açılır.
                    loopStamps.remove(appId)
                    MiniAppAudit.record(context, appId, "restart", "kod değişti — çökme döngüsü kilidi açıldı")
                } else {
                    loopStamps[appId] = cur
                    lastErr = "çökme döngüsü: ${CRASH_LOOP_THRESHOLD} çökme/dk — otomatik yeniden başlatma durduruldu. Hata: $lastErr"
                    break
                }
            }
        }
        openErrors[appId] = lastErr ?: "Uygulama başlatılamadı"
        return null
    }

    /** Kullanıcı "Yeniden başlat" derse çökme sayacı penceresini kaydırıp baştan dener. */
    @Synchronized
    fun restart(context: Context, appId: String): MiniAppRhinoHost? {
        close(context, appId)
        openErrors.remove(appId)
        MiniAppAudit.record(context, appId, "restart", "kullanıcı yeniden başlattı")
        return open(context, appId)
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

    /** Arka plan tetiklemesi: main.js'i ayrı headless host'ta koşup `onBackground(trigger?)` çağırır. */
    fun runBackgroundTick(context: Context, appId: String, trigger: String? = null) {
        MiniAppBackgroundRuntime.tick(context, appId, trigger)
    }

    /** Süreç ölümü işareti: açık kalan uygulamaları çökme olarak raporla. */
    fun recoverCrashedSessions(context: Context) {
        val dir = crashMarkerDir(context)
        val files = dir.listFiles() ?: return
        for (f in files) {
            val appId = f.name.removeSuffix(".running")
            if (appId.isEmpty() || appId in runningInProcess) continue
            MiniAppAudit.onCrash(context, appId, "önceki oturum düzgün kapanmadan sona erdi (süreç ölümü)")
            runCatching { f.delete() }
        }
    }

    private fun crashMarkerDir(context: Context) = java.io.File(context.applicationContext.filesDir, "miniapp_platform").apply { mkdirs() }

    private fun crashMarker(context: Context, appId: String) = java.io.File(crashMarkerDir(context), "$appId.running")

    private val runningInProcess = ConcurrentHashMap.newKeySet<String>()

    fun closeAll() {
        for (id in hosts.keys.toList()) hosts.remove(id)?.close()
    }
}
