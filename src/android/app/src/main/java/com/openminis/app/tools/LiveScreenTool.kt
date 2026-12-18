package com.openminis.app.tools

import android.graphics.Bitmap
import android.os.Build
import com.openminis.app.accessibility.MinisAccessibilityService
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * [T-live-screen] Dijital asistan gözü: telefonun O ANKİ ekranını canlı görür.
 *
 *  - `see`  : Erişilebilirlik servisinin `takeScreenshot` yeteneğiyle gerçek
 *             piksel görüntüsü alır (API 30+), küçültüp JPEG olarak modele
 *             gönderir (imageData). Model görüntüyü doğrudan görür.
 *  - `read` : Ekran ağacını metin olarak döker (etiket, metin, tıklanabilir
 *             düğmeler, koordinatlar) — ui_read ile aynı yol.
 *  - `read` + `see` birlikte "gör + oku + bas + doğrula" döngüsünü kurar;
 *    basmak için ui_action veya android-a11y-cli kullanılır.
 *
 * Gereken: Erişilebilirlik izni (Settings → Erişilebilirlik). Servis yoksa
 * net bir hata ve yol gösterir; sahte başarı döndürmez.
 */
object LiveScreenTool {
    const val NAME = "live_screen"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Telefonun şu anki ekranını canlı görür/okur. action=see → gerçek ekran " +
            "görüntüsünü (JPEG) döndürür; action=read → ekran ağacı metni (etiketler, düğmeler, " +
            "koordinatlar). Gör → karar ver → ui_action/android-a11y-cli ile bas/yaz → tekrar see/read " +
            "ile doğrula döngüsü için kullan. Erişilebilirlik izni gerekir; yoksa yol gösterir. " +
            "Uygulama içi veriler için ilgili araçları (file_read, memory_get, web_search, " +
            "minis-market-cli vb.) kullan; bu araç yalnızca ekranı görür.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kısa durum başlığı, ör. 'Ekranı gör' / 'Ekranı oku'."),
            "action" to AgentToolParam("string", "see (ekran görüntüsü) veya read (ekran ağacı metni). Varsayılan: see."),
            "display" to AgentToolParam("integer", "Görüntü için ekran kimliği (varsayılan 0 = ana ekran)."),
            "scale" to AgentToolParam("number", "see: 0.05–1.0 ölçek (varsayılan 0.5)."),
            "max_chars" to AgentToolParam("integer", "read: dönülecek en fazla karakter (varsayılan 6000, en çok 12000)."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "action", "display", "scale", "max_chars"),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: android.content.Context? = null): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrElse {
            return ToolExecutionResult("Error: geçersiz argüman: ${it.message}", false,
                errorCode = ToolErrorCode.INVALID_ARGUMENTS)
        }
        val toolTitle = obj.optString("tool_title", "live_screen")
        val action = obj.optString("action", "see").trim().lowercase().ifEmpty { "see" }
        return when (action) {
            "see" -> see(obj, toolTitle)
            "read" -> read(obj, sessionId, toolTitle)
            else -> ToolExecutionResult(
                "Error: bilinmeyen action '$action' (see / read)", false,
                errorCode = ToolErrorCode.INVALID_ARGUMENTS,
                recoveryHint = "action=see ekran görüntüsü, action=read ekran metnidir.",
                toolTitle = toolTitle,
            )
        }
    }

    private fun see(obj: JSONObject, toolTitle: String): ToolExecutionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ToolExecutionResult(
                "Error: ekran görüntüsü Android 11+ (API 30) gerektirir. Bu cihazda `action=read` veya " +
                    "android-a11y-cli read-screen kullan.",
                false, errorCode = ToolErrorCode.UNSUPPORTED, toolTitle = toolTitle,
            )
        }
        val svc = MinisAccessibilityService.getInstance()
            ?: return ToolExecutionResult(
                "Error: Erişilebilirlik servisi çalışmıyor. Settings → Erişilebilirlik → Minis X Ultra'yı aç, " +
                    "sonra tekrar dene. (Alternatif: android-shizuku-cli exec screencap -p)",
                false, errorCode = ToolErrorCode.PERMISSION_DENIED,
                recoveryHint = "Erişilebilirlik iznini aç: Settings → Erişilebilirlik.",
                toolTitle = toolTitle,
            )
        val display = obj.optInt("display", 0)
        val scale = obj.optDouble("scale", 0.5).toFloat().coerceIn(0.05f, 1.0f)
        val shot = svc.captureScreenshot(display)
        val raw = shot.bitmap
            ?: return ToolExecutionResult(
                "Error: ekran görüntüsü alınamadı (${shot.errorCode ?: "TAKE_SCREENSHOT_FAILED"}: " +
                    "${shot.errorMessage ?: "bilinmeyen"}). Erişilebilirlik servisi çalışıyor mu?",
                false, errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle,
            )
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
            val meta = "[ekran ${fullW}x${fullH} | ölçek ${"%.2f".format(scale)} | ${w}x${h} | ${bytes.size} bayt | " +
                "eylem için ui_action veya android-a11y-cli kullan]"
            ToolExecutionResult(
                output = meta, success = true,
                imageData = bytes, imageMimeType = "image/jpeg",
                toolTitle = toolTitle,
            )
        } catch (e: Exception) {
            ToolExecutionResult("Error: görüntü işlenemedi: ${e.message}", false,
                errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle)
        }
    }

    private fun read(obj: JSONObject, sessionId: String?, toolTitle: String): ToolExecutionResult {
        val cap = obj.optInt("max_chars", 6_000).coerceIn(1_000, UiReadTool.MAX_CHARS)
        // ui_read ile aynı yol: misafir kabuğunda android-a11y-cli read-screen.
        val args = JSONObject().apply {
            put("tool_title", toolTitle)
            put("max_chars", cap)
        }
        val r = UiReadTool.execute(args.toString(), sessionId)
        return r.copy(toolTitle = toolTitle)
    }
}
