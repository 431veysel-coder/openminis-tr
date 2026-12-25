package com.openminis.app.ui.canvas

import java.io.File

/** Nasıl yükleneceği: tam dosya ya da bellek sınırı için baş kısmın önizlemesi. */
enum class WebLoadMode { FULL, TRUNCATED_PREVIEW }

data class WebLoadPlan(
    val file: File,
    val mode: WebLoadMode,
    val originalBytes: Long,
    val loadedBytes: Long,
)

/**
 * [T-canvas-deepening] Büyük HTML / medya içeriğinde WebView belleğini sınırlar.
 *
 * Eşiğin altındaki dosya olduğu gibi yüklenir (Chromium `file://` akışını
 * kendisi okur). Eşiği aşan dosya belleğe tamamen alınmaz: 64 KB'lık parçalar
 * hâlinde okunup `.canvas/preview.html` içine yalnızca ilk [maxBytes] kadarı
 * yazılır, sonuna kullanıcıya "önizleme kısaltıldı" diyen bir bant eklenir.
 * Böylece büyük base64 medya gömülü sayfalar renderer'ı boğmaz.
 */
object CanvasWebContent {
    const val MAX_INLINE_BYTES: Long = 1_500_000L
    const val CHUNK_BYTES: Int = 64 * 1024
    const val PREVIEW_FILE: String = ".canvas/preview.html"

    fun plan(file: File, workspaceDir: File, maxBytes: Long = MAX_INLINE_BYTES): WebLoadPlan {
        if (!file.isFile) return WebLoadPlan(file, WebLoadMode.FULL, 0, 0)
        val len = file.length()
        if (len <= maxBytes) return WebLoadPlan(file, WebLoadMode.FULL, len, len)
        val preview = File(workspaceDir, PREVIEW_FILE)
        val written = writeTruncatedPreview(file, preview, maxBytes)
        return WebLoadPlan(preview, WebLoadMode.TRUNCATED_PREVIEW, len, written)
    }

    /** Parçalı kopyalama: dosyanın tamamı hiçbir zaman belleğe alınmaz. */
    private fun writeTruncatedPreview(source: File, dest: File, maxBytes: Long): Long {
        return runCatching {
            dest.parentFile?.mkdirs()
            var total = 0L
            val buf = ByteArray(CHUNK_BYTES)
            dest.outputStream().use { out ->
                source.inputStream().use { input ->
                    while (total < maxBytes) {
                        val want = minOf(buf.size.toLong(), maxBytes - total).toInt()
                        val n = input.read(buf, 0, want)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                    }
                }
                val banner = "\n<div style=\"position:fixed;left:0;right:0;bottom:0;padding:8px 12px;" +
                    "background:#78350f;color:#fde68a;font:13px system-ui;z-index:2147483647\">" +
                    "Large page truncated for preview — open the HTML source export for the full file.</div>\n"
                out.write(banner.toByteArray())
            }
            total
        }.getOrDefault(0L)
    }
}

/**
 * [T-canvas-deepening] WebView renderer çökme koruması (upstream Issue #341
 * sınıfı sorunlar: ağır sayfada renderer süreci çöker, `onRenderProcessGone`
 * yok sayılırsa uygulama da ölür). Durum makinesi saf Kotlin: her çökmede
 * WebView nesnesi yeniden yaratılır (`generation`), kısa süre içinde üst üste
 * [maxRecoveries] çökmede yeniden yaratma bırakılır ve kullanıcıya kalıcı
 * hata durumu gösterilir.
 */
class CanvasRendererGuard(
    private val maxRecoveries: Int = 3,
    private val healWindowMs: Long = 60_000L,
) {
    enum class State { HEALTHY, RECOVERED, EXHAUSTED }

    var state: State = State.HEALTHY
        private set

    /** Her artışta UI yeni bir WebView örneği yaratır. */
    var generation: Int = 0
        private set

    var crashCount: Int = 0
        private set

    /** @return true → WebView'i yeniden yarat; false → yeniden denemeyi bırak. */
    fun onRenderProcessGone(nowMs: Long): Boolean {
        if (crashCount > 0 && nowMs - lastCrashAt > healWindowMs) crashCount = 0
        lastCrashAt = nowMs
        crashCount++
        if (crashCount > maxRecoveries) {
            state = State.EXHAUSTED
            return false
        }
        state = State.RECOVERED
        generation++
        return true
    }

    fun onPageFinished() {
        if (state == State.RECOVERED) state = State.HEALTHY
    }

    fun reset() {
        state = State.HEALTHY
        crashCount = 0
        lastCrashAt = 0L
    }

    private var lastCrashAt: Long = 0L
}
