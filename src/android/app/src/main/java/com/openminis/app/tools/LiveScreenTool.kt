package com.openminis.app.tools

import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import com.openminis.app.accessibility.MinisAccessibilityService
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.screenuse.LiveScreenConfig
import com.openminis.app.screenuse.LiveScreenMetrics
import com.openminis.app.screenuse.LiveScreenSession
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/**
 * [T-live-screen] Dijital asistan gözü: telefonun O ANKİ ekranını canlı görür.
 *
 * [T-live-screen-session] Sürekli açık değildir — istek üzerine açılan bir
 * oturumla çalışır:
 *   - `start` : oturumu açar/uzatır (TTL, varsayılan 120 sn; kullanıcı ayardan
 *               da açabilir). Kullanıcı ya da yapay zekâ çağırabilir.
 *   - `stop`  : oturumu hemen kapatır.
 *   - `see`   : gerçek ekran görüntüsünü (ölçekli JPEG) modele gönderir;
 *               ekran değişmediyse aynı kareyi tekrar göndermez (hash).
 *   - `read`  : ekran ağacını metin olarak döker (etiket/düğme/koordinat).
 *   - `see_read`: görüntü + ekran ağacı metni tek çağrıda (gecikme azaltır).
 */
object LiveScreenTool {
    const val NAME = "live_screen"

    /** [T-live-screen-gate] ScreenUseController kapısına tabi aksiyonlar. */
    private val GATED_ACTIONS = setOf("see", "read", "see_read", "start")

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Telefonun şu anki ekranını canlı görür/okur. Oturum isteğe bağlıdır: " +
            "action=start oturumu açar/uzatır (TTL sn), action=stop kapatır. " +
            "action=see → ekran görüntüsünü (JPEG) döndürür; ekran değişmediyse aynı kareyi " +
            "tekrar göndermez (force=true ile zorlanabilir). action=read → ekran ağacı metni. " +
            "action=see_read → görüntü + metin birlikte (tek çalış). " +
            "Döngü: start → see_read → ui_action/android-a11y-cli ile bas/yaz → see_read ile doğrula → stop. " +
            "action=config → akış ayarlarını (fps, max_size, bitrate_mbps, codec, fallback_auto, profile) oku/yaz. " +
            "Erişilebilirlik izni gerekir; yoksa yol gösterir.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kısa durum başlığı, ör. 'Ekranı gör' / 'Ekranı oku'."),
            "action" to AgentToolParam("string", "start, stop, see, read, see_read, config, status veya history. Varsayılan: see."),
            "display" to AgentToolParam("integer", "Görüntü için ekran kimliği (varsayılan 0 = ana ekran)."),
            "scale" to AgentToolParam("number", "see: 0.05–1.0 ölçek (varsayılan 0.5)."),
            "max_chars" to AgentToolParam("integer", "read: dönülecek en fazla karakter (varsayılan 6000, en çok 12000)."),
            "ttl" to AgentToolParam("integer", "start: oturum süresi saniye (15–900, varsayılan 120)."),
            "force" to AgentToolParam("boolean", "see: ekran değişmemiş olsa da görüntüyü gönder."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "action", "display", "scale", "max_chars", "ttl", "force"),
    )

    /** Aynı kareyi tekrar tekrar göndermemek için son görüntünün özeti. */
    @Volatile private var lastFrameHash: String? = null

    fun execute(argsJson: String, sessionId: String? = null, context: android.content.Context? = null): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrElse {
            return ToolExecutionResult("Error: geçersiz argüman: ${it.message}", false,
                errorCode = ToolErrorCode.INVALID_ARGUMENTS)
        }
        val toolTitle = obj.optString("tool_title", "live_screen")
        val action = obj.optString("action", "see").trim().lowercase().ifEmpty { "see" }
        // [T-live-screen-gate] Kullanıcı ekran kullanımını duraklattı/durdurdu ya da
        // "ekran kapalıyken duraklat" tercihi devrede ise ekranı gözleyen çağrılar
        // çalışmaz — kapı ui_action ile aynıdır (ScreenUseController). stop/status/
        // config her zaman serbesttir.
        if (action in GATED_ACTIONS && com.openminis.app.screenuse.ScreenUseController.isBlocked()) {
            return ToolExecutionResult(
                com.openminis.app.screenuse.ScreenUseController.blockedMessage(),
                false,
                errorCode = ToolErrorCode.PERMISSION_DENIED,
                recoveryHint = "Kullanıcı devam edene kadar bekle; ekrana dokunma.",
                toolTitle = toolTitle,
            )
        }
        return when (action) {
            "start" -> start(obj, context, toolTitle)
            "stop" -> stop(toolTitle, context)
            "see" -> see(obj, toolTitle, context)
            "read" -> read(obj, sessionId, toolTitle)
            "see_read" -> seeRead(obj, sessionId, toolTitle, context)
            "config" -> config(obj, context, toolTitle)
            "status" -> status(toolTitle, context)
            // [T-canli-ekran-09-faz3-kalan] kare geçmişi (bellek içi, son 200 kare özeti)
            "history" -> ToolExecutionResult(
                com.openminis.app.screenuse.live.LiveFrameHistory.toJson(obj.optInt("limit", 20)).toString(2),
                true, toolTitle = toolTitle,
            )
            else -> ToolExecutionResult(
                "Error: bilinmeyen action '$action' (start / stop / see / read / see_read / config / status / history)", false,
                errorCode = ToolErrorCode.INVALID_ARGUMENTS,
                recoveryHint = "action=start oturumu açar, see ekran görüntüsü, read ekran metni, status oturum durumu, config akış ayarları.",
                toolTitle = toolTitle,
            )
        }
    }

    private fun start(obj: JSONObject, context: android.content.Context?, toolTitle: String): ToolExecutionResult {
        val ctx = context ?: return ToolExecutionResult(
            "Error: uygulama bağlamı yok — canlı ekran oturumu açılamadı.", false,
            errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle,
        )
        if (MinisAccessibilityService.getInstance() == null) {
            return ToolExecutionResult(
                "Error: Erişilebilirlik servisi çalışmıyor. Settings → Erişilebilirlik → Minis X Ultra'yı aç, " +
                    "sonra tekrar dene. (Oturum açılamadı.)",
                false, errorCode = ToolErrorCode.PERMISSION_DENIED,
                recoveryHint = "Erişilebilirlik iznini aç: Settings → Erişilebilirlik.",
                toolTitle = toolTitle,
            )
        }
        // [T-live-screen-consent] Kullanıcı ekran paylaşımını bir kez onaylamadan ajan
        // oturum açamaz (arayüz kapısı ile aynı kural — tutarlılık).
        if (!LiveScreenSession.hasConsent(ctx)) {
            return ToolExecutionResult(
                "Error: Kullanıcı canlı ekran paylaşımını henüz onaylamadı. Ayarlar → Arka plan → " +
                    "'Canlı ekran' anahtarını bir kez onaylatmasını isteyin.",
                false, errorCode = ToolErrorCode.PERMISSION_DENIED,
                recoveryHint = "Ayarlar → Arka plan → Canlı ekran satırından onay al; sonra tekrar dene.",
                toolTitle = toolTitle,
            )
        }
        val ttl = if (obj.has("ttl")) obj.optInt("ttl", LiveScreenSession.DEFAULT_TTL_SEC) else LiveScreenSession.ttlSec(ctx)
        LiveScreenSession.start(ctx, ttl, by = "ai")
        lastFrameHash = null
        LiveScreenMetrics.recordAction("start")
        LiveScreenMetrics.audit(ctx, "session_start", "ttl=${ttl}s by=ai")
        val left = LiveScreenSession.remainingSec()
        return ToolExecutionResult(
            "Canlı ekran oturumu açık (${left} sn, ${ttl}s TTL). Şimdi see / read / see_read kullanabilirsin; " +
                "işin bitince action=stop ile kapat.",
            true, toolTitle = toolTitle,
        )
    }

    /** [T-live-screen-status] Oturumun anlık durumu — gözlemdir, ekrana dokunmaz. */
    private fun status(toolTitle: String, context: android.content.Context?): ToolExecutionResult {
        if (context != null) LiveScreenSession.ensureRestored(context)
        val active = LiveScreenSession.isActive()
        val s = LiveScreenSession.state.value
        val text = if (active) {
            "Canlı ekran oturumu AÇIK: ${LiveScreenSession.remainingSec()} sn kaldı · açan=${s.by.ifBlank { "?" }} · ttl=${s.ttlSec}s"
        } else {
            "Canlı ekran oturumu KAPALI. action=start ile aç."
        }
        return ToolExecutionResult(text, true, toolTitle = toolTitle)
    }

    private fun stop(toolTitle: String, context: android.content.Context?): ToolExecutionResult {
        if (context != null) LiveScreenSession.stop(context) else LiveScreenSession.stop()
        // Kullanıcı anahtarı da kapansın: sonraki süreçte oturum dirilmesin.
        if (context != null) {
            runCatching {
                context.applicationContext
                    .getSharedPreferences("live_screen_prefs", android.content.Context.MODE_PRIVATE)
                    .edit().putBoolean("user_enabled", false).apply()
            }
        }
        lastFrameHash = null
        LiveScreenMetrics.recordAction("stop")
        LiveScreenMetrics.audit(context, "session_stop", "by=ai")
        return ToolExecutionResult("Canlı ekran oturumu kapatıldı.", true, toolTitle = toolTitle)
    }

    private fun requireSession(toolTitle: String): ToolExecutionResult? {
        if (LiveScreenSession.isActive()) return null
        return ToolExecutionResult(
            "Error: Canlı ekran oturumu kapalı. Önce action=start ile aç (ya da kullanıcı Ayarlar → Arka plan → " +
                "'Canlı ekran' anahtarını açsın). Sürekli açık değildir; istek üzerine çalışır.",
            false, errorCode = ToolErrorCode.PERMISSION_DENIED,
            recoveryHint = "live_screen action=start",
            toolTitle = toolTitle,
        )
    }

    /** [T-live-screen-perf] Akış ayarlarını okur/yazar (fps, max_size, bitrate_mbps, codec, fallback_auto, profile). */
    private fun config(obj: JSONObject, context: android.content.Context?, toolTitle: String): ToolExecutionResult {
        val ctx = context ?: return ToolExecutionResult(
            "Error: uygulama bağlamı yok — ayarlar okunamadı.", false,
            errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle,
        )
        val hasChange = listOf("fps", "max_size", "bitrate_mbps", "codec", "fallback_auto", "profile")
            .any { obj.has(it) }
        val cfg = if (hasChange) LiveScreenConfig.updateFrom(ctx, obj) else LiveScreenConfig.load(ctx)
        if (hasChange) LiveScreenMetrics.audit(ctx, "config", cfg.toJson().toString())
        return ToolExecutionResult(
            "Canlı ekran ayarları: fps=${cfg.fps}, max_size=${cfg.maxSize}, bitrate=${cfg.bitrateMbps}M, " +
                "codec=${cfg.codec}, fallback_auto=${cfg.fallbackAuto}, profile=${cfg.profile}\n" +
                cfg.toJson().toString(),
            true, toolTitle = toolTitle,
        )
    }

    private fun capture(obj: JSONObject, toolTitle: String, context: android.content.Context? = null): Pair<ToolExecutionResult?, ByteArray?> {
        val t0 = SystemClock.elapsedRealtime()
        val cfg = context?.let { LiveScreenConfig.load(it) } ?: LiveScreenConfig()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ToolExecutionResult(
                "Error: ekran görüntüsü Android 11+ (API 30) gerektirir. Bu cihazda `action=read` kullan.",
                false, errorCode = ToolErrorCode.UNSUPPORTED, toolTitle = toolTitle,
            ) to null
        }
        val svc = MinisAccessibilityService.getInstance()
            ?: return ToolExecutionResult(
                "Error: Erişilebilirlik servisi çalışmıyor. Settings → Erişilebilirlik → Minis X Ultra'yı aç.",
                false, errorCode = ToolErrorCode.PERMISSION_DENIED,
                recoveryHint = "Erişilebilirlik iznini aç: Settings → Erişilebilirlik.",
                toolTitle = toolTitle,
            ) to null
        val display = obj.optInt("display", 0)
        val scale = if (obj.has("scale")) obj.optDouble("scale", cfg.scale().toDouble()).toFloat().coerceIn(0.05f, 1.0f) else cfg.scale()
        val shot = svc.captureScreenshot(display)
        val raw = shot.bitmap
            ?: run {
                val reason = shot.errorCode ?: "TAKE_SCREENSHOT_FAILED"
                LiveScreenMetrics.recordFailure(reason)
                LiveScreenMetrics.audit(context, "fallback", reason, JSONObject().put("display", display))
                return ToolExecutionResult(
                    "Error: ekran görüntüsü alınamadı (${shot.errorCode ?: "TAKE_SCREENSHOT_FAILED"}: " +
                        "${shot.errorMessage ?: "bilinmeyen"})." +
                        " Ekran korumalı (FLAG_SECURE) ya da sistem kısıtlı olabilir; kullanıcıdan ekranı açmasını isteyin.",
                    false, errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle,
                ) to null
            }
        return try {
            val w = (raw.width * scale).toInt().coerceAtLeast(1)
            val h = (raw.height * scale).toInt().coerceAtLeast(1)
            val scaled = if (scale >= 1f) raw else Bitmap.createScaledBitmap(raw, w, h, true)
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
            val bytes = out.toByteArray()
            val fullW = raw.width
            val fullH = raw.height
            if (scaled !== raw) scaled.recycle()
            raw.recycle()
            val meta = "[ekran ${fullW}x${fullH} | ölçek ${"%.2f".format(scale)} | ${w}x${h} | ${bytes.size} bayt]"
            val latency = SystemClock.elapsedRealtime() - t0
            LiveScreenMetrics.recordFrame(latency, bytes.size, "jpeg")
            LiveScreenMetrics.recordAction("see")
            ToolExecutionResult(
                output = meta, success = true,
                imageData = bytes, imageMimeType = "image/jpeg",
                toolTitle = toolTitle,
            ) to bytes
        } catch (e: Exception) {
            ToolExecutionResult("Error: görüntü işlenemedi: ${e.message}", false,
                errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle) to null
        }
    }

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(16)

    private fun see(obj: JSONObject, toolTitle: String, context: android.content.Context? = null): ToolExecutionResult {
        requireSession(toolTitle)?.let { return it }
        val (res, bytes) = capture(obj, toolTitle, context)
        if (res == null || !res.success || bytes == null) {
            return res ?: ToolExecutionResult("Error: ekran alınamadı", false, toolTitle = toolTitle)
        }
        val hash = digest(bytes)
        val force = obj.optBoolean("force", false)
        if (!force && hash == lastFrameHash) {
            return ToolExecutionResult(
                "Ekran DEĞİŞMEDİ (aynı kare, özet $hash). Yeni görüntü gönderilmedi. " +
                    "Bir işlem yaptıysan ui_action sonrası tekrar see kullan; zorlamak için force=true.",
                true, toolTitle = toolTitle,
            )
        }
        lastFrameHash = hash
        return res
    }

    private fun read(obj: JSONObject, sessionId: String?, toolTitle: String): ToolExecutionResult {
        requireSession(toolTitle)?.let { return it }
        val cap = obj.optInt("max_chars", 6_000).coerceIn(1_000, UiReadTool.MAX_CHARS)
        val args = JSONObject().apply {
            put("tool_title", toolTitle)
            put("max_chars", cap)
        }
        return UiReadTool.execute(args.toString(), sessionId).copy(toolTitle = toolTitle)
    }

    /** Görüntü + ekran ağacı tek çağrıda: model aynı turda hem görür hem okur. */
    private fun seeRead(obj: JSONObject, sessionId: String?, toolTitle: String, context: android.content.Context? = null): ToolExecutionResult {
        requireSession(toolTitle)?.let { return it }
        val seeRes = see(obj, toolTitle, context)
        val cap = obj.optInt("max_chars", 6_000).coerceIn(1_000, UiReadTool.MAX_CHARS)
        val readArgs = JSONObject().apply { put("tool_title", toolTitle); put("max_chars", cap) }
        val readRes = UiReadTool.execute(readArgs.toString(), sessionId)
        val readText = readRes.output.take(cap)
        val combined = if (seeRes.success) {
            seeRes.output + "\n--- ekran ağacı ---\n" + readText
        } else {
            seeRes.output + "\n--- ekran ağacı (görüntü alınamadı) ---\n" + readText
        }
        return ToolExecutionResult(
            output = combined,
            success = seeRes.success || readRes.success,
            imageData = seeRes.imageData,
            imageMimeType = seeRes.imageMimeType,
            toolTitle = toolTitle,
        )
    }
}
