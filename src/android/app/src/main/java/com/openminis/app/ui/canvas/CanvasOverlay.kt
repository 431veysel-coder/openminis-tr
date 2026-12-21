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
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R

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
 */
fun DrawScope.drawAnnotations(items: List<CanvasAnnotation>, size: Size) {
    if (size.width <= 0f || size.height <= 0f) return
    val strokeBase = size.width
    for (a in items) {
        val col = Color(a.color)
        val w = (a.width * strokeBase).coerceAtLeast(2f)
        when (a.tool) {
            CanvasTool.PEN, CanvasTool.HIGHLIGHTER, CanvasTool.ERASER -> {
                if (a.points.size < 2) continue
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
                val from = a.points.firstOrNull() ?: continue
                val to = a.points.lastOrNull() ?: continue
                val sx = from.x * size.width
                val sy = from.y * size.height
                val ex = to.x * size.width
                val ey = to.y * size.height
                drawLine(col, Offset(sx, sy), Offset(ex, ey), strokeWidth = w, cap = StrokeCap.Round)
                val ang = kotlin.math.atan2((ey - sy).toDouble(), (ex - sx).toDouble())
                val head = (size.width * 0.035f).coerceAtLeast(14f)
                for (d in listOf(2.6, -2.6)) {
                    val hx = ex + (kotlin.math.cos(ang + d) * head).toFloat()
                    val hy = ey + (kotlin.math.sin(ang + d) * head).toFloat()
                    drawLine(col, Offset(ex, ey), Offset(hx, hy), strokeWidth = w, cap = StrokeCap.Round)
                }
            }
            CanvasTool.RECT -> {
                val first = a.points.firstOrNull() ?: continue
                val last = a.points.lastOrNull() ?: first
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
            CanvasTool.NOTE, CanvasTool.TEXT -> {
                val p = a.points.firstOrNull() ?: continue
                val cx = p.x * size.width
                val cy = p.y * size.height
                drawCircle(color = col, radius = (w * 2.5f).coerceAtLeast(7f), center = Offset(cx, cy))
                drawCircle(color = Color.Black.copy(alpha = 0.6f), radius = (w * 2.5f).coerceAtLeast(7f), center = Offset(cx, cy), style = Stroke(width = 2f))
            }
        }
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
