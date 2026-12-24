package com.openminis.app.screenuse

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.openminis.app.sandbox.PRootKernel
import java.io.File
import java.io.FileOutputStream

/**
 * [T-screen-use] Ekran kullanımı overlay'i:
 *  - Üstte durum rozeti: "● Ekranı kullanıyorum" / "⏸ Duraklatıldı" / "✓ Bitti" /
 *    "■ Durduruldu"; üzerinde Duraklat/Devam, Durdur, Kalem düğmeleri.
 *  - Tam ekran saydam katman: ajanın bastığı/kaydırdığı noktada **fare imleci**
 *    (beyaz halka + kırmızı nokta; kaydırmada hedefe ok).
 *  - Kalem modu: kullanıcı ekrana çizdiklerini çizer; kalem düğmesine tekrar
 *    basınca çizim PNG olarak /var/minis/attachments'a kaydedilir (ajan
 *    `read_image` ile görebilir).
 */
internal object ScreenUseOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var appCtx: Context? = null
    private var wm: WindowManager? = null
    private var badge: View? = null
    private var badgeParams: WindowManager.LayoutParams? = null
    private var statusText: TextView? = null
    private var actionButton: TextView? = null
    private var penButton: TextView? = null
    private var layer: PointerLayerView? = null
    private var layerParams: WindowManager.LayoutParams? = null
    private var hideRunnable: Runnable? = null

    fun onState(context: Context, s: ScreenUseController.State) {
        appCtx = context.applicationContext
        main.post { apply(s) }
    }

    fun movePointer(context: Context, x: Float, y: Float, x2: Float? = null, y2: Float? = null) {
        appCtx = context.applicationContext
        main.post {
            ensureLayer()
            layer?.animateTo(x, y, x2, y2)
        }
    }

    fun scheduleIdleHide() {
        val r = Runnable {
            if (ScreenUseController.state.value.phase == ScreenUseController.Phase.DONE) {
                removeBadge()
                layer?.clearPointer()
            }
        }
        hideRunnable?.let { main.removeCallbacks(it) }
        hideRunnable = r
        main.postDelayed(r, 1500)
    }

    private fun canDraw(ctx: Context): Boolean =
        runCatching { Settings.canDrawOverlays(ctx) }.getOrDefault(false)

    private var overlayWarned = false

    /**
     * [T-screen-use-overlay-notice] Overlay izni yoksa ajan ekrana dokunurken
     * kullanıcı hiçbir gösterge görmez (ne rozet ne fare). Sessiz kalmak yerine
     * bir kez bildirim ver: dokununca overlay izni ayarı açılır.
     */
    private fun notifyMissingOverlayOnce(ctx: Context) {
        if (overlayWarned) return
        overlayWarned = true
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return
            val channelId = com.openminis.app.scheduled.ScheduledTaskManager.CHANNEL_ID
            if (nm.getNotificationChannel(channelId) == null) {
                nm.createNotificationChannel(
                    android.app.NotificationChannel(
                        channelId, "Scheduled Tasks", android.app.NotificationManager.IMPORTANCE_DEFAULT,
                    ),
                )
            }
            val intent = android.content.Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:${ctx.packageName}"),
            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = android.app.PendingIntent.getActivity(
                ctx, 0x5C2E, intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
            )
            val n = androidx.core.app.NotificationCompat.Builder(ctx, channelId)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle(ctx.getString(com.openminis.app.R.string.screen_use_overlay_missing_title))
                .setContentText(ctx.getString(com.openminis.app.R.string.screen_use_overlay_missing_body))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            nm.notify(0x5C2E, n)
        }
    }

    private fun apply(s: ScreenUseController.State) {
        val ctx = appCtx ?: return
        if (!canDraw(ctx)) {
            if (s.phase == ScreenUseController.Phase.WORKING) notifyMissingOverlayOnce(ctx)
            return
        }
        when (s.phase) {
            ScreenUseController.Phase.IDLE, ScreenUseController.Phase.STOPPED -> {
                // [T-screen-use-fix] Kalem açıkken iş biterse/duraklatılırsa katman
                // dokunulabilir kalıp kullanıcının ekranını kilitlerdi: kalemi kapat.
                removeBadge()
                layer?.clearPointer()
                layer?.penMode = false
                updateLayerTouchable(false)
                return
            }
            else -> {
                showBadge(ctx, s)
                ensureLayer()
            }
        }
        layer?.penMode = s.pen
        updateLayerTouchable(s.pen)
    }

    private fun updateLayerTouchable(pen: Boolean) {
        val ctx = appCtx ?: return
        val p = layerParams ?: return
        val w = wm ?: return
        val v = layer ?: return
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            (if (pen) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        if (p.flags != flags) {
            p.flags = flags
            runCatching { w.updateViewLayout(v, p) }
        }
    }

    private fun ensureLayer() {
        val ctx = appCtx ?: return
        if (layer != null) return
        val w = wm ?: (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).also { wm = it }
        val v = PointerLayerView(ctx)
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        runCatching { w.addView(v, p) }
        layer = v
        layerParams = p
    }

    private fun showBadge(ctx: Context, s: ScreenUseController.State) {
        val w = wm ?: (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).also { wm = it }
        val text: String = when (s.phase) {
            ScreenUseController.Phase.WORKING -> "● Ekranı kullanıyorum" + if (s.label.isBlank()) "" else " · ${s.label}"
            ScreenUseController.Phase.PAUSED -> "⏸ Duraklatıldı"
            ScreenUseController.Phase.DONE -> "✓ Bitti" + if (s.label.isBlank()) "" else " · ${s.label}"
            else -> ""
        }
        if (badge == null) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.TRANSPARENT)
                val pad = dp(ctx, 8)
                setPadding(pad, pad, pad, pad)
            }
            val st = TextView(ctx).apply {
                setTextColor(Color.WHITE)
                textSize = 12f
                setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
                background = pill(ctx, "#E6101115")
            }
            val act = button(ctx, "Duraklat") {
                val c = appCtx ?: return@button
                if (ScreenUseController.state.value.phase == ScreenUseController.Phase.PAUSED) {
                    ScreenUseController.resume(c)
                } else if (ScreenUseController.state.value.phase == ScreenUseController.Phase.WORKING) {
                    ScreenUseController.pause(c)
                }
            }
            val stop = button(ctx, "Durdur") {
                val c = appCtx ?: return@button
                ScreenUseController.stop(c)
            }
            val pen = button(ctx, "Kalem") {
                val c = appCtx ?: return@button
                val on = !ScreenUseController.state.value.pen
                if (!on) ScreenUseOverlay.exportInk(c)
                ScreenUseController.setPen(c, on)
            }
            row.addView(st)
            row.addView(act)
            row.addView(stop)
            row.addView(pen)
            val p = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(ctx, 36)
            }
            runCatching { w.addView(row, p) }
            badge = row
            badgeParams = p
            statusText = st
            actionButton = act
            penButton = pen
        }
        statusText?.text = text
        actionButton?.text = if (s.phase == ScreenUseController.Phase.PAUSED) "Devam" else "Duraklat"
        penButton?.text = if (s.pen) "Kalemi Bitir" else "Kalem"
    }

    private fun removeBadge() {
        val v = badge ?: return
        val w = wm
        runCatching { w?.removeView(v) }
        badge = null
        badgeParams = null
        statusText = null
        actionButton = null
        penButton = null
    }

    private fun button(ctx: Context, label: String, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            text = label
            textSize = 12f
            setTextColor(Color.WHITE)
            setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
            background = pill(ctx, "#E61F2937")
            setOnClickListener { onClick() }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            lp.marginStart = dp(ctx, 6)
            layoutParams = lp
        }

    private fun pill(ctx: Context, color: String) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 999f
        setColor(Color.parseColor(color))
    }

    private fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    /**
     * Kullanıcının kalemle çizdiklerini PNG'ye çevirip /var/minis/attachments'a
     * yazar; ajan `read_image` ile açıp "şurası" diye gösterilen yeri görür.
     */
    private fun exportInk(ctx: Context) {
        val v = layer ?: return
        val bmp = v.exportInkBitmap() ?: return
        try {
            val dir = PRootKernel.resolveHostPath("/var/minis/attachments")
                ?: File(ctx.filesDir, "attachments").apply { mkdirs() }
            val file = File(dir, "screen-drawing-${System.currentTimeMillis()}.png")
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val note = File(dir, "screen-drawing-son.txt")
            note.writeText(file.absolutePath)
        } catch (_: Throwable) {
            // kayıt başarısız olursa sessizce geç: çizim zaten ekranda göründü
        } finally {
            bmp.recycle()
            v.inkClear()
        }
    }
}

/** Tam ekran fare imleci + kalem çizim katmanı. */
private class PointerLayerView(ctx: Context) : View(ctx) {
    private val density = resources.displayMetrics.density
    private val pointerFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val pointerEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#66000000"); style = Paint.Style.STROKE; strokeWidth = 2f * density
    }
    private val pointerDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFFF3B30") }
    private val swipePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC1E88E5"); style = Paint.Style.STROKE; strokeWidth = 4f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFF3B30"); style = Paint.Style.STROKE
        strokeWidth = 6f * density; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private var curX = -1f
    private var curY = -1f
    private var fromX = -1f
    private var fromY = -1f
    private var toX = -1f
    private var toY = -1f
    private var anim: ValueAnimator? = null

    private val ink = ArrayList<Path>()
    private var stroke: Path? = null

    var penMode: Boolean = false
        set(v) {
            field = v
            if (!v) stroke = null
            invalidate()
        }

    /** Kaydırma çizgisi yalnızca x2/y2 verildiğinde çizilir (tap'te çizgi yok). */
    private var swipe: Boolean = false

    fun animateTo(x: Float, y: Float, x2: Float? = null, y2: Float? = null) {
        anim?.cancel()
        swipe = x2 != null && y2 != null
        fromX = if (curX < 0f) x else curX
        fromY = if (curY < 0f) y else curY
        toX = x2 ?: x
        toY = y2 ?: y
        anim = ValueAnimator.ofFloat(0f, 1f).setDuration(280).apply {
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                curX = fromX + (toX - fromX) * t
                curY = fromY + (toY - fromY) * t
                invalidate()
            }
            start()
        }
    }

    fun clearPointer() {
        anim?.cancel()
        curX = -1f
        curY = -1f
        invalidate()
    }

    fun inkClear() {
        ink.clear()
        stroke = null
        invalidate()
    }

    fun exportInkBitmap(): Bitmap? {
        if (ink.isEmpty()) return null
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        ink.forEach { c.drawPath(it, inkPaint) }
        return bmp
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (penMode) {
            ink.forEach { canvas.drawPath(it, inkPaint) }
            stroke?.let { canvas.drawPath(it, inkPaint) }
        }
        if (curX >= 0f) {
            if (swipe) {
                canvas.drawLine(fromX, fromY, toX, toY, swipePaint)
            }
            val r = 16f * density
            canvas.drawCircle(curX, curY, r, pointerFill)
            canvas.drawCircle(curX, curY, r, pointerEdge)
            canvas.drawCircle(curX, curY, 4f * density, pointerDot)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!penMode) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val p = Path().apply { moveTo(event.x, event.y) }
                stroke = p
                ink.add(p)
            }
            MotionEvent.ACTION_MOVE -> stroke?.lineTo(event.x, event.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> stroke = null
        }
        invalidate()
        return true
    }
}
