package com.openminis.app.ui.canvas

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Dışa aktarma dosya adları ve klasörü: `<workspace>/.canvas/exports/`. */
object CanvasExportPaths {
    const val DIR = ".canvas/exports"

    fun dir(workspaceDir: File): File = File(workspaceDir, DIR)

    fun stamp(now: Long): String {
        val s = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
        return s.format(java.util.Date(now))
    }

    fun png(workspaceDir: File, now: Long = System.currentTimeMillis()): File =
        File(dir(workspaceDir), "canvas-${stamp(now)}.png")

    fun pdf(workspaceDir: File, now: Long = System.currentTimeMillis()): File =
        File(dir(workspaceDir), "canvas-${stamp(now)}.pdf")

    fun html(workspaceDir: File, entryName: String, now: Long = System.currentTimeMillis()): File {
        val base = entryName.substringBeforeLast('.', entryName).ifBlank { "canvas" }
        return File(dir(workspaceDir), "$base-${stamp(now)}.html")
    }
}

/**
 * [T-canvas-deepening] Anotasyon katmanını bitmap üzerine Android
 * `graphics.Canvas` ile çizer (WebView anlık görüntüsü + çizimler = tek PNG/PDF).
 * Compose overlay'in piksel karşılığıdır: katman görünürlüğü, dönüş ve
 * vurgulama halkası aynı kuralları izler.
 */
object CanvasBitmapRenderer {

    fun composite(
        base: Bitmap,
        items: List<CanvasAnnotation>,
        hiddenLayers: Set<CanvasLayer>,
    ): Bitmap {
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val w = out.width.toFloat()
        val h = out.height.toFloat()
        val strokeBase = w
        val ordered = items.filter { it.layer !in hiddenLayers && it.tool != CanvasTool.SELECT }
            .sortedBy { it.layer.storageOrder }
        for (a in ordered) {
            val col = Color.argb(
                255,
                (a.color shr 16 and 0xFF).toInt(),
                (a.color shr 8 and 0xFF).toInt(),
                (a.color and 0xFF).toInt(),
            )
            val stroke = max(a.width * strokeBase, 2f)
            val b = CanvasSelection.bbox(a)
            val pivotX = b.cx * w
            val pivotY = b.cy * h
            c.save()
            if (a.rotationDeg != 0f) c.rotate(a.rotationDeg, pivotX, pivotY)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = col
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            when (a.tool) {
                CanvasTool.PEN, CanvasTool.HIGHLIGHTER, CanvasTool.ERASER -> {
                    if (a.points.size >= 2) {
                        val path = Path()
                        a.points.forEachIndexed { i, p ->
                            if (i == 0) path.moveTo(p.x * w, p.y * h) else path.lineTo(p.x * w, p.y * h)
                        }
                        if (a.tool == CanvasTool.HIGHLIGHTER) {
                            paint.alpha = 90
                            paint.strokeWidth = stroke * 3f
                        } else if (a.tool == CanvasTool.ERASER) {
                            paint.color = Color.WHITE
                            paint.alpha = 220
                        }
                        c.drawPath(path, paint)
                    }
                }
                CanvasTool.ARROW -> {
                    val from = a.points.firstOrNull()
                    val to = a.points.lastOrNull()
                    if (from != null && to != null) {
                        val sx = from.x * w; val sy = from.y * h
                        val ex = to.x * w; val ey = to.y * h
                        c.drawLine(sx, sy, ex, ey, paint)
                        val ang = atan2((ey - sy).toDouble(), (ex - sx).toDouble())
                        val head = max(w * 0.035f, 14f)
                        for (d in listOf(2.6, -2.6)) {
                            val hx = ex + (cos(ang + d) * head).toFloat()
                            val hy = ey + (sin(ang + d) * head).toFloat()
                            c.drawLine(ex, ey, hx, hy, paint)
                        }
                    }
                }
                CanvasTool.RECT -> {
                    val first = a.points.firstOrNull()
                    val last = a.points.lastOrNull() ?: first
                    if (first != null && last != null) {
                        val r = RectF(
                            min(first.x, last.x) * w, min(first.y, last.y) * h,
                            max(first.x, last.x) * w, max(first.y, last.y) * h,
                        )
                        c.drawRoundRect(r, 8f, 8f, paint)
                    }
                }
                CanvasTool.NOTE, CanvasTool.TEXT -> {
                    val p = a.points.firstOrNull()
                    if (p != null) {
                        val cx = p.x * w; val cy = p.y * h
                        val radius = max(stroke * 2.5f, 7f)
                        paint.style = Paint.Style.FILL
                        c.drawCircle(cx, cy, radius, paint)
                        paint.style = Paint.Style.STROKE
                        paint.color = Color.argb(160, 0, 0, 0)
                        paint.strokeWidth = 2f
                        c.drawCircle(cx, cy, radius, paint)
                        val text = a.text
                        if (!text.isNullOrBlank()) {
                            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = Color.WHITE
                                textSize = max(w * 0.028f, 10f)
                            }
                            c.drawText(text.take(40), (cx + radius + 6f).coerceAtMost(w - 10f), (cy - radius).coerceAtLeast(12f), tp)
                        }
                    }
                }
                CanvasTool.SELECT -> Unit
            }
            if (a.highlighted) {
                val hp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = Color.argb(255, 255, 179, 0)
                    strokeWidth = 3f
                }
                val pad = 6f
                c.drawRoundRect(
                    RectF(
                        b.minX * w - pad, b.minY * h - pad,
                        b.maxX * w + pad, b.maxY * h + pad,
                    ),
                    10f, 10f, hp,
                )
            }
            c.restore()
        }
        return out
    }
}

/** [T-canvas-deepening] PNG / PDF / HTML kaynağı dışa aktarma. */
object CanvasExport {

    const val MAX_DIMENSION = 2048

    fun exportPng(
        workspaceDir: File,
        webViewBitmap: Bitmap?,
        items: List<CanvasAnnotation>,
        hiddenLayers: Set<CanvasLayer> = emptySet(),
        now: Long = System.currentTimeMillis(),
    ): File? {
        val base = webViewBitmap ?: Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        return runCatching {
            val composited = CanvasBitmapRenderer.composite(base, items, hiddenLayers)
            val file = CanvasExportPaths.png(workspaceDir, now)
            file.parentFile?.mkdirs()
            FileOutputStream(file).use { out ->
                composited.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            if (composited !== base) composited.recycle()
            file
        }.getOrNull()
    }

    fun exportPdf(
        workspaceDir: File,
        webViewBitmap: Bitmap?,
        items: List<CanvasAnnotation>,
        hiddenLayers: Set<CanvasLayer> = emptySet(),
        now: Long = System.currentTimeMillis(),
    ): File? {
        val base = webViewBitmap ?: Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        return runCatching {
            val composited = CanvasBitmapRenderer.composite(base, items, hiddenLayers)
            val scaled = scaleDown(composited)
            val doc = PdfDocument()
            val page = doc.startPage(
                PdfDocument.PageInfo.Builder(scaled.width, scaled.height, 1).create()
            )
            page.canvas.drawBitmap(scaled, 0f, 0f, null)
            doc.finishPage(page)
            val file = CanvasExportPaths.pdf(workspaceDir, now)
            file.parentFile?.mkdirs()
            FileOutputStream(file).use { doc.writeTo(it) }
            doc.close()
            if (scaled !== composited) scaled.recycle()
            if (composited !== base) composited.recycle()
            file
        }.getOrNull()
    }

    private fun scaleDown(src: Bitmap): Bitmap {
        val maxDim = max(src.width, src.height)
        if (maxDim <= MAX_DIMENSION) return src
        val ratio = MAX_DIMENSION.toFloat() / maxDim
        return Bitmap.createScaledBitmap(src, (src.width * ratio).toInt(), (src.height * ratio).toInt(), true)
    }
}

/**
 * [T-canvas-deepening] HTML kaynağını dışa aktarır: giriş dosyasının bir
 * kopyası `.canvas/exports/<ad>-<zaman>.html` olarak yazılır; yanına çizim
 * katmanı JSON'u (`.annotations.json`) eklenir ki çizimler de kaybolmasın.
 */
object CanvasHtmlExport {
    fun export(workspaceDir: File, entryRelative: String, annotationsJson: String, now: Long = System.currentTimeMillis()): File? {
        val rel = CanvasPathGuard.normalizeRelative(entryRelative) ?: return null
        val src = CanvasPathGuard.resolve(workspaceDir, rel)?.host ?: return null
        if (!src.isFile) return null
        return runCatching {
            val dest = CanvasExportPaths.html(workspaceDir, src.name, now)
            dest.parentFile?.mkdirs()
            src.copyTo(dest, overwrite = true)
            runCatching {
                File(dest.parentFile, dest.nameWithoutExtension + ".annotations.json").writeText(annotationsJson)
            }
            dest
        }.getOrNull()
    }
}
