package com.openminis.app.ui.canvas

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * [T-canvas-deepening] Seçim, taşıma, boyutlandırma, döndürme ve çizgi
 * sadeleştirme için saf geometri yardımcıları (JVM'de test edilir).
 * Tüm koordinatlar göreli (0..1). Dönüşümler nokta listesini doğrudan
 * günceller; `rotationDeg` ayrı saklanır ve çizimde uygulanır.
 */
object CanvasSelection {

    data class Box(val minX: Float, val minY: Float, val maxX: Float, val maxY: Float) {
        val cx: Float get() = (minX + maxX) / 2f
        val cy: Float get() = (minY + maxY) / 2f
        val width: Float get() = maxX - minX
        val height: Float get() = maxY - minY
    }

    enum class Handle { NONE, MOVE, SCALE, ROTATE }

    const val SCALE_HANDLE_TOLERANCE = 0.035f
    const val ROTATE_HANDLE_OFFSET = 0.055f
    const val MIN_SIZE = 0.02f
    const val MAX_STROKE_POINTS = 600
    const val MIN_POINT_DISTANCE = 0.002f

    fun bbox(a: CanvasAnnotation): Box {
        if (a.points.isEmpty()) return Box(0f, 0f, 0f, 0f)
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (p in a.points) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        // Tek noktalı notların sıfır alanlı bbox'ında dokunma alanı bırak.
        if (maxX - minX < 0.01f) { minX -= 0.02f; maxX += 0.02f }
        if (maxY - minY < 0.01f) { minY -= 0.02f; maxY += 0.02f }
        return Box(minX.coerceIn(0f, 1f), minY.coerceIn(0f, 1f), maxX.coerceIn(0f, 1f), maxY.coerceIn(0f, 1f))
    }

    /** `rotationDeg` uygulanmış nokta (bbox merkezi etrafında). */
    fun rotated(a: CanvasAnnotation, p: CanvasPoint): CanvasPoint {
        if (a.rotationDeg == 0f) return p
        val b = bbox(a)
        val rad = Math.toRadians(a.rotationDeg.toDouble())
        val dx = p.x - b.cx
        val dy = p.y - b.cy
        val x = b.cx + (dx * cos(rad) - dy * sin(rad)).toFloat()
        val y = b.cy + (dx * sin(rad) + dy * cos(rad)).toFloat()
        return CanvasPoint(x, y)
    }

    private fun distToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        if (len2 <= 1e-12f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    fun hit(a: CanvasAnnotation, x: Float, y: Float, tolerance: Float = 0.03f): Boolean {
        val pts = a.points.map { rotated(a, it) }
        if (pts.isEmpty()) return false
        return when (a.tool) {
            CanvasTool.NOTE, CanvasTool.TEXT -> {
                val p = pts.first()
                hypot(x - p.x, y - p.y) <= tolerance + 0.03f
            }
            CanvasTool.RECT -> {
                val b = Box(
                    minOf(pts.first().x, pts.last().x), minOf(pts.first().y, pts.last().y),
                    maxOf(pts.first().x, pts.last().x), maxOf(pts.first().y, pts.last().y),
                )
                val inside = x in b.minX..b.maxX && y in b.minY..b.maxY
                val nearEdge = abs(x - b.minX) <= tolerance || abs(x - b.maxX) <= tolerance ||
                    abs(y - b.minY) <= tolerance || abs(y - b.maxY) <= tolerance
                inside || nearEdge
            }
            CanvasTool.ARROW, CanvasTool.PEN, CanvasTool.HIGHLIGHTER, CanvasTool.ERASER -> {
                var best = Float.MAX_VALUE
                for (i in 0 until pts.size - 1) {
                    val d = distToSegment(x, y, pts[i].x, pts[i].y, pts[i + 1].x, pts[i + 1].y)
                    if (d < best) best = d
                }
                if (pts.size == 1) best = hypot(x - pts[0].x, y - pts[0].y)
                best <= tolerance + a.width / 2f
            }
            CanvasTool.SELECT -> false
        }
    }

    /** En üstteki (son çizilen) isabetli öğe; gizli katmanlar atlanır. */
    fun hitTest(
        items: List<CanvasAnnotation>,
        x: Float,
        y: Float,
        tolerance: Float = 0.03f,
        hiddenLayers: Set<CanvasLayer> = emptySet(),
    ): CanvasAnnotation? = items.lastOrNull { it.layer !in hiddenLayers && it.tool != CanvasTool.SELECT && hit(it, x, y, tolerance) }

    fun move(a: CanvasAnnotation, dx: Float, dy: Float): CanvasAnnotation =
        a.copy(points = a.points.map { CanvasPoint((it.x + dx).coerceIn(0f, 1f), (it.y + dy).coerceIn(0f, 1f)) })

    /** Bbox sol-üst köşesi sabit kalarak ölçekler. Minimum boyut korunur. */
    fun scale(a: CanvasAnnotation, sx: Float, sy: Float): CanvasAnnotation {
        val b = bbox(a)
        val safeX = sx.coerceAtLeast(0.05f)
        val safeY = sy.coerceAtLeast(0.05f)
        val scaled = a.points.map { p ->
            CanvasPoint(
                (b.minX + (p.x - b.minX) * safeX).coerceIn(0f, 1f),
                (b.minY + (p.y - b.minY) * safeY).coerceIn(0f, 1f),
            )
        }
        return a.copy(points = scaled)
    }

    /** Hedef sağ-alt köşeye göre ölçek oranı; sıfır boyutlu öğede 1 döner. */
    fun scaleFactorFor(a: CanvasAnnotation, targetX: Float, targetY: Float): Pair<Float, Float> {
        val b = bbox(a)
        val sx = if (b.width > MIN_SIZE / 2f) (targetX - b.minX) / b.width else 1f
        val sy = if (b.height > MIN_SIZE / 2f) (targetY - b.minY) / b.height else 1f
        return sx.coerceAtLeast(0.05f) to sy.coerceAtLeast(0.05f)
    }

    fun rotate(a: CanvasAnnotation, deg: Float): CanvasAnnotation =
        a.copy(rotationDeg = normalizeDeg(a.rotationDeg + deg))

    fun normalizeDeg(deg: Float): Float {
        var d = deg % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    /** Bir noktada hangi tutamaç var: döndürme tutamacı üst-orta üstte, ölçek sağ-altta. */
    fun handleAt(a: CanvasAnnotation, x: Float, y: Float, tolerance: Float = SCALE_HANDLE_TOLERANCE): Handle {
        val b = bbox(a)
        // Dönüşü geri çevirip tutamaçları dönmemiş bbox üzerinde hesapla.
        val rad = Math.toRadians(-a.rotationDeg.toDouble())
        val dx = x - b.cx
        val dy = y - b.cy
        val lx = b.cx + (dx * cos(rad) - dy * sin(rad)).toFloat()
        val ly = b.cy + (dx * sin(rad) + dy * cos(rad)).toFloat()
        val rotateHandleY = (b.minY - ROTATE_HANDLE_OFFSET).coerceAtLeast(0f)
        if (hypot(lx - b.cx, ly - rotateHandleY) <= tolerance) return Handle.ROTATE
        if (hypot(lx - b.maxX, ly - b.maxY) <= tolerance) return Handle.SCALE
        if (lx in (b.minX - tolerance)..(b.maxX + tolerance) && ly in (b.minY - tolerance)..(b.maxY + tolerance)) {
            return Handle.MOVE
        }
        return Handle.NONE
    }

    /** Sürükleme sırasında döndürme açısı: merkezden işaretçiye açı değişimi. */
    fun angleDelta(a: CanvasAnnotation, fromX: Float, fromY: Float, toX: Float, toY: Float): Float {
        val b = bbox(a)
        val a1 = Math.toDegrees(atan2((fromY - b.cy).toDouble(), (fromX - b.cx).toDouble())).toFloat()
        val a2 = Math.toDegrees(atan2((toY - b.cy).toDouble(), (toX - b.cx).toDouble())).toFloat()
        return normalizeDeg(a2 - a1)
    }

    /**
     * Çizim sırasında nokta seyreltme: son noktadan [minDistance]'dan yakın
     * olanlar atılır. Çok sayıda öğede çizim döngüsünün yükünü azaltır.
     * [maxPoints] aşılırsa eşit aralıklı örneklemeye düşülür.
     */
    fun simplify(points: List<CanvasPoint>, minDistance: Float = MIN_POINT_DISTANCE, maxPoints: Int = MAX_STROKE_POINTS): List<CanvasPoint> {
        if (points.size <= 2) return points
        val out = ArrayList<CanvasPoint>(points.size)
        out.add(points.first())
        var last = points.first()
        for (i in 1 until points.size) {
            val p = points[i]
            if (hypot(p.x - last.x, p.y - last.y) >= minDistance) {
                out.add(p)
                last = p
            }
        }
        val tail = points.last()
        if (out.last() != tail) out.add(tail)
        if (out.size <= maxPoints) return out
        val step = (out.size - 1).toFloat() / (maxPoints - 1)
        val sampled = ArrayList<CanvasPoint>(maxPoints)
        for (i in 0 until maxPoints) sampled.add(out[(i * step).toInt().coerceIn(0, out.size - 1)])
        sampled[sampled.size - 1] = tail
        return sampled
    }
}
