package com.openminis.app.miniapp.platform

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [T-miniapp-platform] Denetim günlüğü + kullanım/performans metrikleri.
 *
 * - Günlük: her uygulama için son [MAX_LINES] olay (çağrı, izin reddi, çökme,
 *   ağ isteği, cihaz aracı). Dosya: `files/miniapp_logs/<appId>.jsonl`.
 * - Metrikler: başlatma sayısı, ortalama başlangıç süresi, hata/çökme sayısı,
 *   çağrı sayısı — `files/miniapp_metrics.json`.
 */
object MiniAppAudit {
    /** [T-miniapp-v2-audit] Tek satır sınırı; aşan satırlar günlük arşive taşınır. */
    private const val MAX_LINES = MiniAppLimits.LOG_LINES
    private const val METRICS_FILE = "miniapp_metrics.json"
    private const val LOG_DIR = "miniapp_logs"
    private val MIRRORED = setOf("net", "background", "timer", "restart", "device.record", "device.audio")

    private fun archiveFile(context: Context, appId: String, day: String = today()): File =
        File(File(context.applicationContext.filesDir, LOG_DIR).apply { mkdirs() }, "$appId-$day.jsonl")

    private fun today(): String =
        SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    /** [T-miniapp-v2-audit] 7 günden eski arşiv günlüklerini siler. */
    private fun pruneArchives(context: Context, appId: String) {
        val cutoff = System.currentTimeMillis() - MiniAppLimits.LOG_RETENTION_DAYS * 24L * 3600 * 1000
        val dir = File(context.applicationContext.filesDir, LOG_DIR)
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.startsWith("$appId-") && f.lastModified() < cutoff) runCatching { f.delete() }
        }
    }

    data class Entry(val tsMs: Long, val kind: String, val detail: String, val denied: Boolean)

    data class Metrics(
        val launches: Int = 0,
        val crashes: Int = 0,
        val calls: Int = 0,
        val denials: Int = 0,
        val errorCount: Int = 0,
        val lastStartMs: Long = 0L,
        val avgStartMs: Long = 0L,
        val lastLaunchMs: Long = 0L,
        val lastCrash: String = "",
    )

    private fun logFile(context: Context, appId: String): File =
        File(File(context.applicationContext.filesDir, LOG_DIR).apply { mkdirs() }, "$appId.jsonl")

    @Synchronized
    fun record(context: Context, appId: String, kind: String, detail: String, denied: Boolean = false) {
        runCatching {
            val f = logFile(context, appId)
            val line = JSONObject()
                .put("ts", System.currentTimeMillis())
                .put("kind", kind)
                .put("detail", detail.take(400))
                .put("denied", denied)
                .toString()
            val existing = if (f.isFile) f.readLines() else emptyList()
            val all = existing + line
            val trimmed = all.takeLast(MAX_LINES)
            val overflow = all.dropLast(MAX_LINES)
            if (overflow.isNotEmpty()) {
                // [T-miniapp-v2-audit] Taşan satırlar günlük arşive eklenir; 7 günden
                // eski arşivler state sırasında temizlenir.
                val arch = archiveFile(context, appId)
                val prev = if (arch.isFile) arch.readLines() else emptyList()
                arch.writeText((prev + overflow).takeLast(MAX_LINES * 2).joinToString("\n"))
                pruneArchives(context, appId)
            }
            f.writeText(trimmed.joinToString("\n"))
            // [T-miniapp-platform] masaüstü "son olaylar" şeridine yansıt (yansıtma anahtarı açıksa).
            if (denied || kind == "crash" || kind.startsWith("call") || kind in MIRRORED) {
                runCatching {
                    com.openminis.app.desktop.DesktopEvents.push(context, "$appId: $kind — ${detail.take(80)}")
                }
            }
        }
    }

    fun recent(context: Context, appId: String, limit: Int = 50): List<Entry> {
        val f = logFile(context, appId)
        if (!f.isFile) return emptyList()
        return runCatching {
            f.readLines().takeLast(limit).mapNotNull { line ->
                val o = runCatching { JSONObject(line) }.getOrNull() ?: return@mapNotNull null
                Entry(o.optLong("ts"), o.optString("kind"), o.optString("detail"), o.optBoolean("denied"))
            }
        }.getOrDefault(emptyList())
    }

    fun formatTime(tsMs: Long): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(tsMs))

    // ---- metrikler ----

    private fun metricsFile(context: Context) = File(context.applicationContext.filesDir, METRICS_FILE)

    private fun readMetrics(context: Context): MutableMap<String, Metrics> {
        val out = LinkedHashMap<String, Metrics>()
        val f = metricsFile(context)
        if (!f.isFile) return out
        runCatching {
            val o = JSONObject(f.readText())
            o.keys().forEach { id ->
                val m = o.optJSONObject(id) ?: return@forEach
                out[id] = Metrics(
                    launches = m.optInt("launches"),
                    crashes = m.optInt("crashes"),
                    calls = m.optInt("calls"),
                    denials = m.optInt("denials"),
                    errorCount = m.optInt("errors"),
                    lastStartMs = m.optLong("lastStartMs"),
                    avgStartMs = m.optLong("avgStartMs"),
                    lastLaunchMs = m.optLong("lastLaunchMs"),
                    lastCrash = m.optString("lastCrash", ""),
                )
            }
        }
        return out
    }

    private fun writeMetrics(context: Context, map: Map<String, Metrics>) {
        runCatching {
            val o = JSONObject()
            map.forEach { (id, m) ->
                o.put(id, JSONObject()
                    .put("launches", m.launches).put("crashes", m.crashes)
                    .put("calls", m.calls).put("denials", m.denials).put("errors", m.errorCount)
                    .put("lastStartMs", m.lastStartMs).put("avgStartMs", m.avgStartMs)
                    .put("lastLaunchMs", m.lastLaunchMs).put("lastCrash", m.lastCrash))
            }
            metricsFile(context).writeText(o.toString())
        }
    }

    @Synchronized
    fun metrics(context: Context, appId: String): Metrics = readMetrics(context)[appId] ?: Metrics()

    @Synchronized
    fun onLaunch(context: Context, appId: String) {
        val all = readMetrics(context)
        val m = all[appId] ?: Metrics()
        all[appId] = m.copy(launches = m.launches + 1, lastLaunchMs = System.currentTimeMillis(),
            lastStartMs = if (m.lastStartMs == 0L) System.currentTimeMillis() else m.lastStartMs)
        writeMetrics(context, all)
    }

    @Synchronized
    fun onStarted(context: Context, appId: String, startMs: Long) {
        val all = readMetrics(context)
        val m = all[appId] ?: Metrics()
        val n = (m.launches.coerceAtLeast(1)).toLong()
        val avg = if (m.avgStartMs == 0L) startMs else (m.avgStartMs * (n - 1) + startMs) / n
        all[appId] = m.copy(lastStartMs = startMs, avgStartMs = avg)
        writeMetrics(context, all)
    }

    @Synchronized
    fun onCrash(context: Context, appId: String, message: String) {
        val all = readMetrics(context)
        val m = all[appId] ?: Metrics()
        all[appId] = m.copy(crashes = m.crashes + 1, errorCount = m.errorCount + 1,
            lastCrash = message.take(300))
        writeMetrics(context, all)
        record(context, appId, "crash", message.take(300))
    }

    @Synchronized
    fun onCall(context: Context, appId: String, method: String, denied: Boolean = false) {
        val all = readMetrics(context)
        val m = all[appId] ?: Metrics()
        all[appId] = m.copy(
            calls = m.calls + 1,
            denials = m.denials + if (denied) 1 else 0,
        )
        writeMetrics(context, all)
        if (method.isNotBlank() && !method.startsWith("storage.") && !method.startsWith("files.")) {
            record(context, appId, if (denied) "denied" else "call", method, denied)
        }
    }

    fun allMetrics(context: Context): Map<String, Metrics> = readMetrics(context)

    /** Son [windowMs] içindeki çökme kayıtlarının sayısı (çökme döngüsü koruması). */
    fun recentCrashCount(context: Context, appId: String, windowMs: Long = 60_000L): Int {
        val entries = recent(context, appId, MAX_LINES)
        // Kullanıcı "Yeniden başlat" dediyse (restart kaydı) çökme penceresi oradan başlar:
        // manuel yeniden başlatma, çökme döngüsü kilidini açar.
        val lastRestart = entries.filter { it.kind == "restart" }.maxOfOrNull { it.tsMs } ?: 0L
        val since = maxOf(System.currentTimeMillis() - windowMs, lastRestart)
        return entries.count { it.kind == "crash" && it.tsMs > since }
    }
}
