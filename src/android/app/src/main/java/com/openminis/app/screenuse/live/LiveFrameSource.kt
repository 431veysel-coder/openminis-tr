package com.openminis.app.screenuse.live

import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import com.openminis.app.accessibility.MinisAccessibilityService
import java.io.ByteArrayOutputStream

/**
 * [T-live-intervention-v2] Kare kaynağı soyutlaması.
 *
 * Bugün tek uygulama [AccessibilityFrameSource]: erişilebilirlik
 * `takeScreenshot` (API 30+) ile tek kare çeker — izin ekranı istemez.
 * İleride MediaProjection (sürekli akış) ve VirtualDisplay (arka plan
 * uygulamaları) aynı arayüzü uygular; üst katman değişmez.
 */
interface FrameSource {
    val name: String
    /** Anlık kare. Başarısızsa null + [lastError]. */
    fun capture(
        scale: Float,
        includeJpeg: Boolean,
        includeTree: Boolean,
        jpegQuality: Int = 72,
    ): ScreenSnapshot?
    val lastError: String?
}

class AccessibilityFrameSource : FrameSource {
    override val name: String = "accessibility"

    override var lastError: String? = null
        private set

    override fun capture(
        scale: Float,
        includeJpeg: Boolean,
        includeTree: Boolean,
        jpegQuality: Int,
    ): ScreenSnapshot? {
        lastError = null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            lastError = "ACCESSIBILITY_SCREENSHOT_NEEDS_API30"
            return null
        }
        val service = MinisAccessibilityService.getInstance()
        if (service == null) {
            lastError = "ACCESSIBILITY_SERVICE_NOT_RUNNING"
            return null
        }
        val shot = runCatching { service.captureScreenshot() }.getOrNull()
        val raw: Bitmap? = shot?.bitmap
        if (raw == null) {
            lastError = shot?.errorCode ?: "TAKE_SCREENSHOT_FAILED"
            return null
        }
        val fullW = raw.width
        val fullH = raw.height
        try {
            val targetW = (fullW * scale).toInt().coerceAtLeast(1)
            val targetH = (fullH * scale).toInt().coerceAtLeast(1)
            val scaled = if (scale != 1f) Bitmap.createScaledBitmap(raw, targetW, targetH, true) else raw
            var jpeg: ByteArray? = null
            if (includeJpeg) {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(40, 90), out)
                jpeg = out.toByteArray()
            }
            val tree = if (includeTree) runCatching { readTree(service) }.getOrNull() else null
            var secureGuess = false
            val sig = runCatching {
                val tiny = Bitmap.createScaledBitmap(raw, 32, 32, true)
                val px = IntArray(32 * 32)
                tiny.getPixels(px, 0, 32, 0, 0, 32, 32)
                if (tiny !== raw) tiny.recycle()
                // [T-live-intervention-secure] FLAG_SECURE penceresi sistem tarafından
                // siyah kare olarak döner; hepsi siyahsa "güvenli pencere olabilir" işaretle.
                secureGuess = px.all { (it and 0x00FFFFFF) == 0 }
                ScreenChangeGate().signatureOf(px, 32, 32)
            }.getOrNull()
            if (scaled !== raw) scaled.recycle()
            return ScreenSnapshot(
                takenAtMs = SystemClock.elapsedRealtime(),
                displayId = 0,
                width = targetW,
                height = targetH,
                jpeg = jpeg,
                treeText = tree,
                signature = sig,
                secure = secureGuess,
            )
        } finally {
            raw.recycle()
        }
    }

    private fun readTree(service: MinisAccessibilityService): String? {
        // UiReadTool'un kullandığı döküm yolu — erişilebilirlik kökü varsa metin üretir.
        val root = runCatching { service.rootInActiveWindow }.getOrNull() ?: return null
        val sb = StringBuilder()
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 12 || sb.length > 6000) return
            val label = node.text?.toString()?.takeIf { it.isNotBlank() }
                ?: node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
            if (label != null) {
                val b = android.graphics.Rect()
                node.getBoundsInScreen(b)
                sb.append("  ".repeat(depth)).append(label.take(80))
                    .append(" @").append(b.centerX()).append(",").append(b.centerY())
                if (node.isClickable) sb.append(" [tıkla]")
                sb.append('\n')
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return sb.toString().ifBlank { null }
    }
}
