package com.openminis.app.screenuse.live

import android.content.Context

/**
 * [T-canli-ekran-01-akis] Kare kaynakları ve düşüş zinciri (atölye 02.1 §2.1).
 *
 * Öncelik: MediaProjection (izinliyse, sürekli akış) → Accessibility
 * (`takeScreenshot`, API 30+). Hiçbiri yoksa oturum `DEGRADED`.
 */
class MediaProjectionFrameSource : FrameSource {

    override val name: String = "mediaprojection"

    override var lastError: String? = null
        private set

    override fun capture(
        scale: Float,
        includeJpeg: Boolean,
        includeTree: Boolean,
        jpegQuality: Int,
    ): ScreenSnapshot? {
        lastError = null
        if (!MediaProjectionHold.isActive()) {
            lastError = MediaProjectionHold.lastError() ?: "PROJECTION_NOT_ACTIVE"
            return null
        }
        // MediaProjection ağaç metni vermez (erişilebilirlik kaynağının işi);
        // includeTree istense bile treeText null döner — çağıran gerekiyorsa
        // AccessibilityFrameSource'a düşer (bkz. LiveFrameSources.captureWithFallback).
        val snap = MediaProjectionHold.latest(scale, if (includeJpeg) jpegQuality else jpegQuality)
        if (snap == null) lastError = "FRAME_NOT_READY"
        return snap
    }
}

object LiveFrameSources {

    /** Kaynak sırası: MediaProjection izni varsa o, sonra erişilebilirlik. */
    fun pick(ctx: Context): FrameSource? {
        if (MediaProjectionHold.isActive()) return MediaProjectionFrameSource()
        return AccessibilityFrameSource()
    }

    /** Kaynak adı (gösterim/denetim için). */
    fun pickName(ctx: Context): String = pick(ctx)?.name ?: "none"

    /**
     * Kare al; MediaProjection ağaç isteyene ağaç veremediği için `includeTree`
     * açıkken erişilebilirlik kaynağı önceliklidir (screen_read yolu).
     */
    fun capture(
        ctx: Context,
        scale: Float,
        includeJpeg: Boolean,
        includeTree: Boolean,
        jpegQuality: Int,
    ): ScreenSnapshot? {
        if (includeTree) {
            return AccessibilityFrameSource().capture(scale, includeJpeg, true, jpegQuality)
        }
        val first = pick(ctx) ?: return null
        val snap = first.capture(scale, includeJpeg, false, jpegQuality)
        if (snap != null) return snap
        // Düşüş: MediaProjection hata verdiyse erişilebilirliği dene
        if (first.name == "mediaprojection") {
            return AccessibilityFrameSource().capture(scale, includeJpeg, false, jpegQuality)
        }
        return null
    }
}
