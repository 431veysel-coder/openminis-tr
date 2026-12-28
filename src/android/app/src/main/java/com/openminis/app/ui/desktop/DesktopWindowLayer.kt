package com.openminis.app.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.desktop.DesktopWindowStore
import com.openminis.app.ui.theme.m3Icon
import kotlin.math.roundToInt

/**
 * [T-miniapp-platform] Masaüstü pencere katmanı.
 *
 * Açık pencereler ekranın üzerinde normalize koordinatlarla (0..1) çizilir:
 *  - başlık çubuğundan sürükle → [DesktopWindowStore.move]
 *  - "Aç" → pencere hedefi ekrana/uygulamaya gider ([DesktopWindowRouter])
 *  - "küçült" → görev çubuğuna iner; görev çubuğundan tekrar öne gelir
 *  - "kapat" → pencerelerden düşer
 */
@Composable
internal fun DesktopWindowLayer(
    onActivate: (kind: String, target: String, label: String) -> Unit,
) {
    val windows by DesktopWindowStore.windows.collectAsStateWithLifecycle()
    val visible = windows.filter { !it.minimized }.sortedBy { it.z }
    if (visible.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cw = maxWidth
        val ch = maxHeight
        val density = LocalDensity.current
        for (w in visible) {
            val xDp = cw * w.x
            val yDp = ch * w.y
            val wDp = cw * w.w
            val hDp = ch * w.h
            Card(
                modifier = Modifier
                    .offset { IntOffset(xDp.roundToPx(), yDp.roundToPx()) }
                    .size(wDp, hDp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .pointerInput(w.id) {
                                detectDragGestures { change, drag ->
                                    change.consume()
                                    val dx = with(density) { drag.x.toDp() } / cw
                                    val dy = with(density) { drag.y.toDp() } / ch
                                    DesktopWindowStore.move(w.id, dx.value, dy.value)
                                }
                            }
                            .padding(start = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(w.title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        IconButton(onClick = { DesktopWindowStore.minimize(w.id, true) }, modifier = Modifier.size(36.dp)) {
                            Icon(m3Icon(Icons.Filled.KeyboardArrowDown), contentDescription = "Küçült")
                        }
                        IconButton(onClick = { DesktopWindowStore.close(w.id) }, modifier = Modifier.size(36.dp)) {
                            Icon(m3Icon(Icons.Filled.Close), contentDescription = "Kapat")
                        }
                    }
                    Column(
                        Modifier.fillMaxSize().padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("${w.kind} · ${w.target.ifBlank { "—" }}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            LayerButton("Aç") { onActivate(w.kind, w.target, w.title) }
                            LayerButton("Öne al") { DesktopWindowStore.focus(w.id) }
                        }
                    }
                }
            }
        }
    }
}

/** [T-miniapp-platform] Görev çubuğu: açık + küçültülmüş pencereler. */
@Composable
internal fun DesktopTaskbar() {
    val windows by DesktopWindowStore.windows.collectAsStateWithLifecycle()
    if (windows.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Pencereler:", style = MaterialTheme.typography.labelSmall)
        for (w in windows.sortedBy { it.z }) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (w.minimized) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.clickable { DesktopWindowStore.focus(w.id) },
            ) {
                Text(w.title.take(12), Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun LayerButton(label: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.clickable { onClick() },
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(m3Icon(Icons.Filled.OpenInNew), contentDescription = null, modifier = Modifier.size(16.dp))
            Text(" $label", style = MaterialTheme.typography.labelMedium)
        }
    }
}
