package com.openminis.app.ui.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.ui.theme.m3Icon

/**
 * [T-canvas-deepening] Tuvalin üst şeridi: kapat, başlık, mod/araç düğmeleri.
 * CanvasScreen'den ayrıldı (dosya boyutu politikası + okunabilirlik); durum
 * CanvasScreen'de kalır, burası yalnızca çağrıları iletir.
 */
@Composable
fun CanvasTopStrip(
    title: String,
    handsFreeOn: Boolean,
    viewport: CanvasViewport,
    allowExternal: Boolean,
    hasCheckpoint: Boolean,
    consoleErrorCount: Int,
    onClose: () -> Unit,
    onAppMap: () -> Unit,
    onToggleHandsFree: () -> Unit,
    onHistory: () -> Unit,
    onCheckpoints: () -> Unit,
    onExport: () -> Unit,
    onExportZip: () -> Unit,
    onFiles: () -> Unit,
    onViewport: () -> Unit,
    onTemplates: () -> Unit,
    onToggleNetwork: () -> Unit,
    onRestoreCheckpoint: () -> Unit,
    onConsole: () -> Unit,
    onSnapshot: () -> Unit,
    onRefresh: () -> Unit,
) {
    val viewportLabel = stringResource(
        R.string.canvas_viewport,
        stringResource(
            when (viewport) {
                CanvasViewport.FIT -> R.string.canvas_viewport_fit
                CanvasViewport.PHONE -> R.string.canvas_viewport_phone
                CanvasViewport.TABLET -> R.string.canvas_viewport_tablet
                CanvasViewport.DESKTOP -> R.string.canvas_viewport_desktop
            }
        )
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0x66000000))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = onClose) {
            Icon(m3Icon(Icons.Default.Close), contentDescription = stringResource(R.string.canvas_close), tint = Color.White)
        }
        Text(title, color = Color.White, style = MaterialTheme.typography.titleSmall)
        StripTextButton(stringResource(R.string.canvas_app_map), onClick = onAppMap)
        StripTextButton(
            stringResource(R.string.canvas_hands_free),
            color = if (handsFreeOn) Color(0xFF80CBC4) else Color.White,
            onClick = onToggleHandsFree,
        )
        StripTextButton(stringResource(R.string.canvas_history), onClick = onHistory)
        StripTextButton(stringResource(R.string.canvas_checkpoint_title), onClick = onCheckpoints)
        StripTextButton(stringResource(R.string.canvas_export), onClick = onExport)
        StripTextButton(stringResource(R.string.canvas_export_zip), onClick = onExportZip)
        StripTextButton(stringResource(R.string.canvas_files), onClick = onFiles)
        StripTextButton(viewportLabel, onClick = onViewport)
        StripTextButton(stringResource(R.string.canvas_template), onClick = onTemplates)
        StripTextButton(
            stringResource(R.string.canvas_network_external),
            color = if (allowExternal) Color(0xFF80CBC4) else Color.White,
            modifier = Modifier.background(if (allowExternal) Color(0xFF80CBC4) else Color.Transparent),
            onClick = onToggleNetwork,
        )
        if (hasCheckpoint) {
            StripTextButton(stringResource(R.string.canvas_restore_checkpoint), color = Color(0xFF80CBC4), onClick = onRestoreCheckpoint)
        }
        if (consoleErrorCount > 0) {
            Text(
                text = stringResource(R.string.canvas_console_errors, consoleErrorCount),
                color = Color(0xFFFFB74D),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.clickable { onConsole() }.padding(horizontal = 8.dp),
            )
        }
        IconButton(onClick = onSnapshot) {
            Icon(m3Icon(Icons.Default.CameraAlt), contentDescription = stringResource(R.string.canvas_snapshot), tint = Color.White)
        }
        IconButton(onClick = onRefresh) {
            Icon(m3Icon(Icons.Default.Refresh), contentDescription = stringResource(R.string.canvas_refresh), tint = Color.White)
        }
    }
}

@Composable
private fun StripTextButton(
    label: String,
    color: Color = Color.White,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick, modifier = modifier) {
        Text(label, color = color)
    }
}
