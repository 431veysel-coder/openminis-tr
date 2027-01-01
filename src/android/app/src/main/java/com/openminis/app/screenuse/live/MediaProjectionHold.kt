package com.openminis.app.screenuse.live

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * [T-canli-ekran-01-akis] MediaProjection tutamağı — sürekli kare akışı.
 *
 * Kullanıcı `createScreenCaptureIntent()` sonucuyla döner; [start] o sonuçla
 * `MediaProjection` alır, `ImageReader` + `VirtualDisplay` kurar. [latest]
 * en son kareyi ölçekleyip JPEG'e çevirir.
 *
 * İzin/yaşam döngüsü: izin yoksa [start] false döner (çağıran erişilebilirlik
 * kaynağına düşer — [LiveFrameSources]). Android 14+ her oturumda yeniden onay
 * ister; `registerCallback` çağrısı ön koşuldur.
 */
object MediaProjectionHold {

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var fullW: Int = 0
    private var fullH: Int = 0
    private var lastErrorMsg: String? = null

    @Volatile private var active = false

    fun isActive(): Boolean = active && projection != null

    fun lastError(): String? = lastErrorMsg

    private fun screenSize(ctx: Context): Pair<Int, Int> = runCatching {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)
        m.widthPixels to m.heightPixels
    }.getOrDefault(1080 to 1920)

    /** İzin sonucuyla projeksiyonu başlat. Aynı anda tek tutamak vardır. */
    fun start(ctx: Context, resultCode: Int, data: Intent?): Boolean {
        stop()
        val app = ctx.applicationContext
        val mgr = app.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            ?: run { lastErrorMsg = "MEDIA_PROJECTION_SERVICE yok"; return false }
        if (data == null) { lastErrorMsg = "izin verisi yok"; return false }
        val mp = runCatching { mgr.getMediaProjection(resultCode, data) }.getOrNull()
            ?: run { lastErrorMsg = "MediaProjection alınamadı"; return false }

        // Android 14+: createVirtualDisplay öncesi callback zorunlu.
        runCatching {
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    active = false
                }
            }, Handler(Looper.getMainLooper()))
        }

        val (w, h) = screenSize(app)
        if (w <= 1 || h <= 1) { lastErrorMsg = "ekran boyutu okunamadı"; mp.stop(); return false }
        val rd = runCatching { ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2) }.getOrNull()
            ?: run { lastErrorMsg = "ImageReader açılamadı"; mp.stop(); return false }

        val dpi = app.resources.displayMetrics.densityDpi
        val vd = runCatching {
            mp.createVirtualDisplay(
                "minis-live", w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                rd.surface, null, null,
            )
        }.getOrNull() ?: run {
            lastErrorMsg = "VirtualDisplay açılamadı"; rd.close(); mp.stop(); return false
        }

        projection = mp
        reader = rd
        virtualDisplay = vd
        fullW = w
        fullH = h
        active = true
        lastErrorMsg = null
        return true
    }

    fun stop() {
        active = false
        runCatching { virtualDisplay?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        virtualDisplay = null
        reader = null
        projection = null
    }

    /** En son kareyi ölçekleyip JPEG'e çevirir. Kare yoksa null. */
    fun latest(scale: Float, quality: Int): ScreenSnapshot? {
        val rd = reader ?: return null
        if (!active) return null
        val img: Image = runCatching { rd.acquireLatestImage() }.getOrNull() ?: return null
        try {
            val bmp = imageToBitmap(img) ?: return null
            try {
                val tw = (fullW * scale).toInt().coerceAtLeast(1)
                val th = (fullH * scale).toInt().coerceAtLeast(1)
                val scaled = if (scale != 1f) Bitmap.createScaledBitmap(bmp, tw, th, true) else bmp
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(40, 90), out)
                val jpeg = out.toByteArray()

                // 32x32 gri ızgara imzası + FLAG_SECURE siyah kare tahmini
                var secureGuess = false
                val sig = runCatching {
                    val tiny = Bitmap.createScaledBitmap(bmp, 32, 32, true)
                    val px = IntArray(32 * 32)
                    tiny.getPixels(px, 0, 32, 0, 0, 32, 32)
                    if (tiny !== bmp) tiny.recycle()
                    secureGuess = px.all { (it and 0x00FFFFFF) == 0 }
                    ScreenChangeGate().signatureOf(px, 32, 32)
                }.getOrNull()

                if (scaled !== bmp) scaled.recycle()
                return ScreenSnapshot(
                    takenAtMs = SystemClock.elapsedRealtime(),
                    displayId = 0,
                    width = tw, height = th,
                    jpeg = jpeg,
                    treeText = null,
                    signature = sig,
                    secure = secureGuess,
                )
            } finally {
                bmp.recycle()
            }
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching { img.close() }
        }
    }

    /** RGBA_8888 Image → Bitmap (rowStride dolgusu doğru kesilir). */
    private fun imageToBitmap(img: Image): Bitmap? = runCatching {
        val plane = img.planes.firstOrNull() ?: return null
        val w = img.width
        val h = img.height
        val buf: ByteBuffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        if (pixelStride != 4) return null
        val rowBytes = w * pixelStride
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        if (rowStride == rowBytes) {
            buf.rewind()
            out.copyPixelsFromBuffer(buf)
        } else {
            val padded = ByteArray(rowStride)
            val row = ByteArray(rowBytes)
            val canvas = Canvas(out)
            for (y in 0 until h) {
                buf.position(y * rowStride)
                buf.get(padded, 0, rowStride)
                System.arraycopy(padded, 0, row, 0, rowBytes)
                val one = Bitmap.createBitmap(w, 1, Bitmap.Config.ARGB_8888)
                one.copyPixelsFromBuffer(ByteBuffer.wrap(row))
                canvas.drawBitmap(one, 0f, y.toFloat(), null)
                one.recycle()
            }
        }
        out
    }.getOrNull()

    fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP
}
