package com.openminis.app.ui.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Renk paleti — karanlık zemin üzerinde okunaklı 4 ton. */
private val CANVAS_COLORS = listOf(
    0xFF00E5FF, // cyan
    0xFFFF5252, // red
    0xFFFFD740, // amber
    0xFF69F0AE, // green
)

/**
 * [T-live-canvas] Anotasyonların çizimi. Normalleştirilmiş (0..1) noktalar
 * tuvalin o anki piksel boyutuna ölçeklenir; araç tipine göre kalem yolu,
 * fosforlu kalın çizgi, ok, dikdörtgen ve nokta notu çizilir.
 *
 * [T-canvas-deepening] Gizli katmanlar atlanır, öğe dönüşü (`rotationDeg`)
 * bbox merkezi etrafında uygulanır ve ajanın vurguladığı öğeler çevresine
 * kehribar halka çizilir. Compose `Canvas` donanım hızlandırmalı (GPU)
 * çizer; çizim döngüsü yalnızca görünür öğeleri ve seyreltilmiş noktaları
 * dolaşır ([CanvasSelection.simplify]).
 */
fun DrawScope.drawAnnotations(
    items: List<CanvasAnnotation>,
    size: Size,
    hiddenLayers: Set<CanvasLayer> = emptySet(),
) {
    if (size.width <= 0f || size.height <= 0f) return
    val strokeBase = size.width
    val ordered = items.filter { it.layer !in hiddenLayers && it.tool != CanvasTool.SELECT }
        .sortedBy { it.layer.storageOrder }
    for (a in ordered) {
        val col = Color(a.color)
        val w = (a.width * strokeBase).coerceAtLeast(2f)
        val b = CanvasSelection.bbox(a)
        val pivot = Offset(b.cx * size.width, b.cy * size.height)
        rotate(degrees = a.rotationDeg, pivot = pivot) {
            when (a.tool) {
                CanvasTool.PEN, CanvasTool.HIGHLIGHTER, CanvasTool.ERASER -> {
                    if (a.points.size < 2) return@rotate
                    val path = Path()
                    a.points.forEachIndexed { i, p ->
                        val x = p.x * size.width
                        val y = p.y * size.height
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    val alpha = if (a.tool == CanvasTool.HIGHLIGHTER) 0.35f else 1f
                    drawPath(
                        path = path,
                        color = if (a.tool == CanvasTool.ERASER) Color.White.copy(alpha = 0.85f) else col.copy(alpha = alpha),
                        style = Stroke(width = if (a.tool == CanvasTool.HIGHLIGHTER) w * 3f else w, cap = StrokeCap.Round),
                    )
                }
                CanvasTool.ARROW -> {
                    val from = a.points.firstOrNull()
                    val to = a.points.lastOrNull()
                    if (from != null && to != null) {
                        val sx = from.x * size.width
                        val sy = from.y * size.height
                        val ex = to.x * size.width
                        val ey = to.y * size.height
                        drawLine(col, Offset(sx, sy), Offset(ex, ey), strokeWidth = w, cap = StrokeCap.Round)
                        val ang = atan2((ey - sy).toDouble(), (ex - sx).toDouble())
                        val head = (size.width * 0.035f).coerceAtLeast(14f)
                        for (d in listOf(2.6, -2.6)) {
                            val hx = ex + (cos(ang + d) * head).toFloat()
                            val hy = ey + (sin(ang + d) * head).toFloat()
                            drawLine(col, Offset(ex, ey), Offset(hx, hy), strokeWidth = w, cap = StrokeCap.Round)
                        }
                    }
                }
                CanvasTool.RECT -> {
                    val first = a.points.firstOrNull()
                    val last = a.points.lastOrNull() ?: first
                    if (first != null && last != null) {
                        val x = minOf(first.x, last.x) * size.width
                        val y = minOf(first.y, last.y) * size.height
                        val wpx = kotlin.math.abs(last.x - first.x) * size.width
                        val hpx = kotlin.math.abs(last.y - first.y) * size.height
                        drawRoundRect(
                            color = col,
                            topLeft = Offset(x, y),
                            size = Size(wpx, hpx),
                            cornerRadius = CornerRadius(8f, 8f),
                            style = Stroke(width = w),
                        )
                    }
                }
                CanvasTool.NOTE, CanvasTool.TEXT -> {
                    val p = a.points.firstOrNull()
                    if (p != null) {
                        val cx = p.x * size.width
                        val cy = p.y * size.height
                        drawCircle(color = col, radius = (w * 2.5f).coerceAtLeast(7f), center = Offset(cx, cy))
                        drawCircle(color = Color.Black.copy(alpha = 0.6f), radius = (w * 2.5f).coerceAtLeast(7f), center = Offset(cx, cy), style = Stroke(width = 2f))
                    }
                }
                CanvasTool.SELECT -> Unit
            }
            if (a.highlighted) {
                val pad = 6f
                drawRoundRect(
                    color = Color(0xFFFFB300),
                    topLeft = Offset(b.minX * size.width - pad, b.minY * size.height - pad),
                    size = Size(
                        (b.width * size.width + pad * 2).coerceAtLeast(12f),
                        (b.height * size.height + pad * 2).coerceAtLeast(12f),
                    ),
                    cornerRadius = CornerRadius(10f, 10f),
                    style = Stroke(width = 3f),
                )
            }
        }
    }
}

/**
 * [T-canvas-deepening] Seçili öğenin bbox'ı, döndürme tutamacı (üst-orta
 * üstünde) ve ölçek tutamacı (sağ-alt köşe). Dokunma hedefleri
 * [CanvasSelection.handleAt] ile aynı geometriyi kullanır.
 */
fun DrawScope.drawSelection(a: CanvasAnnotation, size: Size) {
    if (size.width <= 0f || size.height <= 0f) return
    val b = CanvasSelection.bbox(a)
    val pivot = Offset(b.cx * size.width, b.cy * size.height)
    rotate(degrees = a.rotationDeg, pivot = pivot) {
        val left = b.minX * size.width
        val top = b.minY * size.height
        val right = b.maxX * size.width
        val bottom = b.maxY * size.height
        drawRect(
            color = Color(0xFF00E5FF),
            topLeft = Offset(left, top),
            size = Size((right - left).coerceAtLeast(8f), (bottom - top).coerceAtLeast(8f)),
            style = Stroke(width = 2f),
        )
        val rotY = (b.minY - CanvasSelection.ROTATE_HANDLE_OFFSET).coerceAtLeast(0f) * size.height
        val cx = b.cx * size.width
        drawLine(Color(0xFF00E5FF), Offset(cx, top), Offset(cx, rotY), strokeWidth = 2f)
        drawCircle(Color(0xFF00E5FF), radius = 9f, center = Offset(cx, rotY))
        drawRect(
            color = Color(0xFF00E5FF),
            topLeft = Offset(right - 8f, bottom - 8f),
            size = Size(16f, 16f),
        )
    }
}

/** Seçim katmanı: dokunma yakalamayan, yalnızca çizim yapan overlay. */
@Composable
fun CanvasSelectionOverlay(selected: CanvasAnnotation?, tick: Int, modifier: Modifier = Modifier) {
    if (selected == null) return
    Canvas(modifier = modifier) {
        // tick, seçim/dönüşüm değiştiğinde yeniden çizimi tetikler.
        @Suppress("UNUSED_EXPRESSION") tick
        drawSelection(selected, size)
    }
}

/**
 * Kalem paleti: araç seçimi, renk seçimi ve geri al / yinele / tümünü sil.
 */
@Composable
fun CanvasPalette(
    controller: CanvasController,
    tick: Int,
    onChanged: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onClear: () -> Unit,
    onDelete: () -> Unit = { controller.deleteSelected(); onChanged() },
    onLayers: (() -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xCC111827),
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            PaletteToolButton(Icons.Default.OpenWith, R.string.canvas_tool_select, controller.tool == CanvasTool.SELECT) {
                controller.tool = CanvasTool.SELECT; onChanged()
            }
            PaletteToolButton(Icons.Default.Edit, R.string.canvas_tool_pen, controller.tool == CanvasTool.PEN) {
                controller.tool = CanvasTool.PEN; onChanged()
            }
            PaletteToolButton(Icons.Default.Highlight, R.string.canvas_tool_highlighter, controller.tool == CanvasTool.HIGHLIGHTER) {
                controller.tool = CanvasTool.HIGHLIGHTER; onChanged()
            }
            PaletteToolButton(Icons.Default.TrendingUp, R.string.canvas_tool_arrow, controller.tool == CanvasTool.ARROW) {
                controller.tool = CanvasTool.ARROW; onChanged()
            }
            PaletteToolButton(Icons.Default.BorderColor, R.string.canvas_tool_rect, controller.tool == CanvasTool.RECT) {
                controller.tool = CanvasTool.RECT; onChanged()
            }
            PaletteToolButton(Icons.Default.StickyNote2, R.string.canvas_tool_note, controller.tool == CanvasTool.NOTE) {
                controller.tool = CanvasTool.NOTE; onChanged()
            }
            for (c in CANVAS_COLORS) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .size(24.dp)
                        .background(
                            Color(c),
                            RoundedCornerShape(12.dp),
                        )
                        .clickable {
                            controller.color = c
                            onChanged()
                        },
                )
            }
            PaletteToolButton(Icons.AutoMirrored.Filled.Undo, R.string.canvas_undo, false, enabled = controller.canUndo) { onUndo() }
            PaletteToolButton(Icons.AutoMirrored.Filled.Redo, R.string.canvas_redo, false, enabled = controller.canRedo) { onRedo() }
            PaletteToolButton(Icons.Default.Delete, R.string.canvas_delete_selected, false, enabled = controller.selected != null) { onDelete() }
            PaletteToolButton(Icons.Default.Layers, R.string.canvas_layers, false, enabled = onLayers != null) { onLayers?.invoke() }
            PaletteToolButton(Icons.Default.Clear, R.string.canvas_clear, false, enabled = controller.annotations.isNotEmpty()) { onClear() }
        }
    }
}

@Composable
private fun PaletteToolButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    labelRes: Int,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            icon,
            contentDescription = stringResource(labelRes),
            tint = when {
                !enabled -> Color(0x55FFFFFF)
                selected -> Color(0xFF00E5FF)
                else -> Color.White
            },
        )
    }
}
