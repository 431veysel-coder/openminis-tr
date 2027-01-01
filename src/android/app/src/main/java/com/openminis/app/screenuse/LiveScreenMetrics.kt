package com.openminis.app.screenuse

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * [T-live-screen-perf] Canlı ekran akış metrikleri + fallback izi.
 *
 * - `stream` bloğu `/run/minis-host-status.json` içine `HostStatusPublisher` tarafından eklenir:
 *   `{fps, latency_ms, codec, fallback_active, frame_drops, frames, last_action, last_error}`.
 * - `live_screen` bloğu: `{active, goal, fps, last_action}`.
 * - Oturum olayları `files/audit/live-screen-YYYY-MM-DD.log` dosyasına JSON satırı olarak yazılır.
 */
object LiveScreenMetrics {

    private const val AUDIT_MAX_BYTES = 512L * 1024L
    private const val AUDIT_KEEP_LINES = 400
    private const val WINDOW = 12
    private val frameTimes = ArrayDeque<Long>()
    private val auditDf = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    @Volatile private var latencyMs: Long = 0L
    @Volatile private var codec: String = "jpeg-ir"
    @Volatile private var fallbackActive: Boolean = false
    @Volatile private var frameDrops: Int = 0
    @Volatile private var frames: Int = 0
    @Volatile private var lastAction: String = ""
    @Volatile private var lastError: String? = null
    @Volatile private var goal: String = ""
    // [T-canli-ekran-01-akis] Akış sayaçları: gönderilen kare baytı + zorlanan (heartbeat) kare.
    @Volatile private var bytesSent: Long = 0L
    @Volatile private var framesForced: Int = 0

    @Synchronized
    fun recordFrame(lat: Long, bytes: Int, codecName: String = "jpeg-ir") {
        val now = System.currentTimeMillis()
        frameTimes.addLast(now)
        while (frameTimes.size > WINDOW) frameTimes.removeFirst()
        latencyMs = lat
        codec = codecName
        frames += 1
        if (bytes > 0) bytesSent += bytes
        fallbackActive = false
    }

    @Synchronized
    fun recordFailure(reason: String) {
        frameDrops += 1
        lastError = reason.take(160)
        fallbackActive = true
    }

    /** [T-canli-ekran-01-akis] Değişim yokken kalp atışıyla gönderilen kare. */
    fun recordForced() {
        framesForced += 1
    }

    /** [T-canli-ekran-00-guvenlik] Kare bilinçli atlandı (hassas uygulama vb.). */
    fun recordSkipped(reason: String) {
        frameDrops += 1
        lastError = ("atlandı: " + reason).take(160)
    }

    fun recordFallback(reason: String) {
        fallbackActive = true
        lastError = reason.take(160)
    }

    fun recordAction(action: String, goalText: String? = null) {
        lastAction = action.take(32)
        if (!goalText.isNullOrBlank()) goal = goalText.take(200)
    }

    fun reset() {
        synchronized(this) {
            frameTimes.clear()
            latencyMs = 0
            frameDrops = 0
            frames = 0
            bytesSent = 0L
            framesForced = 0
            lastError = null
            fallbackActive = false
        }
    }

    fun fps(): Double {
        val ts = synchronized(this) { frameTimes.toList() }
        if (ts.size < 2) return 0.0
        val span = (ts.last() - ts.first()).coerceAtLeast(1L)
        return ((ts.size - 1) * 1000.0 / span).coerceAtMost(120.0)
    }

    fun streamJson(): JSONObject = JSONObject().apply {
        put("fps", String.format(Locale.US, "%.1f", fps()).toDouble())
        put("latency_ms", latencyMs)
        put("codec", codec)
        put("fallback_active", fallbackActive)
        put("frame_drops", frameDrops)
        put("frames", frames)
        put("bytes_sent", bytesSent)
        put("frames_forced", framesForced)
        put("last_action", lastAction)
        lastError?.let { put("last_error", it) }
    }

    fun liveScreenJson(active: Boolean): JSONObject = JSONObject().apply {
        put("active", active)
        put("goal", goal)
        put("fps", String.format(Locale.US, "%.1f", fps()).toDouble())
        put("last_action", lastAction)
        // [T-live-screen-statusbar] Sandbox `minis-live-screen status` için oturum ayrıntısı.
        val s = LiveScreenSession.state.value
        put("remaining_sec", if (active) LiveScreenSession.remainingSec() else 0)
        put("by", if (active) s.by else "")
        put("ttl_sec", if (active) s.ttlSec else 0)
    }

    /** [T-live-screen-audit-view] Son oturum olayları (yeniden eskiye) — ayarlardaki
     *  "son oturumlar" satırı için. Dosya yoksa boş döner, asla fırlatmaz. */
    fun recentAudit(context: Context, n: Int = 5): List<String> {
        return runCatching {
            val dir = File(context.applicationContext.filesDir, "audit")
            val day = auditDf.format(Date())
            val file = File(dir, "live-screen-$day.log")
            if (!file.exists()) return emptyList()
            file.readLines().takeLast(n).reversed()
        }.getOrDefault(emptyList())
    }

    /** `key=...`, `api_key=...`, `token=...`, `Bearer ...` desenlerini maskeler. */
    internal fun maskSecrets(text: String): String {
        if (text.isEmpty()) return text
        var out = text.replace(Regex("(?i)(key|api_key|apikey|token|secret)=([^&\\s\"']+)"), "$1=***")
        out = out.replace(Regex("(?i)Bearer\\s+[A-Za-z0-9._\\-]{8,}"), "Bearer ***")
        return out
    }

    /** Oturum olayını `files/audit/live-screen-YYYY-MM-DD.log` dosyasına ekler (asla fırlatmaz). */
    fun audit(context: Context?, action: String, detail: String = "", extra: JSONObject? = null) {
        val ctx = context ?: return
        runCatching {
            val dir = File(ctx.filesDir, "audit").also { it.mkdirs() }
            val day = auditDf.format(Date())
            val file = File(dir, "live-screen-$day.log")
            val rec = JSONObject().apply {
                put("ts", System.currentTimeMillis())
                put("action", action)
                // [T-canli-ekran-00-guvenlik] Denetim satirinda API anahtari/sir gorunmez.
                put("detail", maskSecrets(detail.take(300)))
                extra?.let { k -> k.keys().forEach { key -> put(key, maskSecrets(k.opt(key)?.toString() ?: "")) } }
            }
            file.appendText(rec.toString() + "\n")
            // [T-live-screen-audit-cap] Günlük sınırsız büyümesin: sınırı aşınca
            // yalnız son AUDIT_KEEP_LINES satır kalır.
            if (file.length() > AUDIT_MAX_BYTES) {
                val kept = file.readLines().takeLast(AUDIT_KEEP_LINES)
                file.writeText(kept.joinToString("\n") + "\n")
            }
        }
    }
}
