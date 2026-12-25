package com.openminis.app.ui.canvas

import android.graphics.Bitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import java.io.File

/**
 * [T-canvas-deepening] Katman paneli: HTML içerik, çizim, not ve ajan
 * işaretleri ayrı katmanlar olarak açılıp kapatılabilir. Gizlenen katman
 * çizimde görünmez ve ajan istemine de girmez.
 */
@Composable
fun CanvasLayersPanel(
    controller: CanvasController,
    htmlVisible: Boolean,
    onHtmlVisibleChange: (Boolean) -> Unit,
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.canvas_layers)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                LayerRow(R.string.canvas_layer_html, htmlVisible) { onHtmlVisibleChange(it) }
                for (layer in CanvasLayer.annotationLayers) {
                    LayerRow(labelFor(layer), controller.isLayerVisible(layer)) { visible ->
                        controller.setLayerVisible(layer, visible)
                        onChanged()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.canvas_close)) }
        },
    )
}

private fun labelFor(layer: CanvasLayer): Int = when (layer) {
    CanvasLayer.HTML -> R.string.canvas_layer_html
    CanvasLayer.DRAWING -> R.string.canvas_layer_drawing
    CanvasLayer.NOTES -> R.string.canvas_layer_notes
    CanvasLayer.AGENT -> R.string.canvas_layer_agent
}

@Composable
private fun LayerRow(labelRes: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(stringResource(labelRes), style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * [T-canvas-deepening] Adlandırılmış checkpoint diyaloğu: isim verip kaydet,
 * listeden birine dön ("şu checkpoint'ten devam et") veya sil. Geri yükleme
 * hem çizim/not katmanlarını hem HTML kopyasını geri getirir; geri alınabilir.
 */
@Composable
fun CanvasCheckpointsDialog(
    workspaceDir: File,
    controller: CanvasController,
    entryFile: File?,
    onRestored: () -> Unit,
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(CanvasNamedCheckpoints.list(workspaceDir)) }
    var status by remember { mutableStateOf<String?>(null) }
    val savedTemplate = stringResource(R.string.canvas_checkpoint_saved)
    val restoredTemplate = stringResource(R.string.canvas_checkpoint_restored)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.canvas_checkpoint_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text(stringResource(R.string.canvas_checkpoint_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        val cp = CanvasNamedCheckpoints.save(workspaceDir, name, controller.exportState(), entryFile)
                        if (cp != null) {
                            status = savedTemplate.format(cp.name)
                            list = CanvasNamedCheckpoints.list(workspaceDir)
                            name = ""
                        }
                    },
                ) { Text(stringResource(R.string.canvas_checkpoint_save)) }
                if (list.isEmpty()) {
                    Text(stringResource(R.string.canvas_checkpoint_empty), style = MaterialTheme.typography.bodySmall)
                }
                for (cp in list) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(cp.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = {
                            val loaded = CanvasNamedCheckpoints.load(workspaceDir, cp.name) ?: return@TextButton
                            controller.restoreState(loaded.state, undoable = true)
                            if (entryFile != null) CanvasNamedCheckpoints.restoreEntry(loaded, entryFile)
                            status = restoredTemplate.format(loaded.name)
                            onRestored()
                            onChanged()
                        }) { Text(stringResource(R.string.canvas_checkpoint_restore)) }
                        TextButton(onClick = {
                            CanvasNamedCheckpoints.delete(workspaceDir, cp.name)
                            list = CanvasNamedCheckpoints.list(workspaceDir)
                        }) { Text(stringResource(R.string.canvas_checkpoint_delete)) }
                    }
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.canvas_close)) }
        },
    )
}

/**
 * [T-canvas-deepening] Dışa aktarma diyaloğu: tuvalin son hali görsel (PNG),
 * PDF veya HTML kaynağı olarak `.canvas/exports/` altına yazılır.
 */
@Composable
fun CanvasExportDialog(
    workspaceDir: File,
    entryRelative: String,
    controller: CanvasController,
    captureBitmap: () -> Bitmap?,
    onDismiss: () -> Unit,
) {
    var status by remember { mutableStateOf<String?>(null) }
    val done = stringResource(R.string.canvas_export_done)
    val failed = stringResource(R.string.canvas_export_failed)
    val hidden = controller.hiddenLayers + if (!controller.isLayerVisible(CanvasLayer.HTML)) setOf(CanvasLayer.HTML) else emptySet()
    val items = controller.annotations

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.canvas_export)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = {
                    val f = CanvasExport.exportPng(workspaceDir, captureBitmap(), items, hidden)
                    status = if (f != null) done.format(f.name) else failed
                }) { Text(stringResource(R.string.canvas_export_png)) }
                TextButton(onClick = {
                    val f = CanvasExport.exportPdf(workspaceDir, captureBitmap(), items, hidden)
                    status = if (f != null) done.format(f.name) else failed
                }) { Text(stringResource(R.string.canvas_export_pdf)) }
                TextButton(onClick = {
                    val f = CanvasHtmlExport.export(workspaceDir, entryRelative, controller.exportJson())
                    status = if (f != null) done.format(f.name) else failed
                }) { Text(stringResource(R.string.canvas_export_html)) }
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.canvas_close)) }
        },
    )
}

/** [T-canvas-deepening] Hazır şablon seçimi diyaloğu (CanvasScreen'den ayrıldı). */
@Composable
fun CanvasTemplatesDialog(
    onPick: (CanvasTemplates.Kind) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.canvas_template)) },
        text = {
            Column {
                for (k in CanvasTemplates.Kind.entries) {
                    Text(
                        text = stringResource(
                            when (k) {
                                CanvasTemplates.Kind.BLANK -> R.string.canvas_tpl_blank
                                CanvasTemplates.Kind.LANDING -> R.string.canvas_tpl_landing
                                CanvasTemplates.Kind.PORTFOLIO -> R.string.canvas_tpl_portfolio
                                CanvasTemplates.Kind.APP_SCREEN -> R.string.canvas_tpl_app
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(k) }
                            .padding(vertical = 10.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.canvas_cancel)) }
        },
    )
}
