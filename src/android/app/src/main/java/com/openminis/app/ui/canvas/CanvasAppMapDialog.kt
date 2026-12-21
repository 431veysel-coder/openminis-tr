package com.openminis.app.ui.canvas

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.openminis.app.R
import java.io.File

/**
 * [T-live-canvas-v2] Uygulama Haritası (3. mod): katalogdaki ekranları listeler;
 * seçilince "Şimdi" iskeletini ve buton/metin dökümünü gösterir; "Uygula
 * (derleme ister)" yalnız `designer/app-map/change-request.md` yazar —
 * uygulama kodu değişmez (uyarı ekranda yazar).
 */
@Composable
fun CanvasAppMapDialog(
    screens: List<CanvasAppScreen>,
    workspaceDir: File,
    onDismiss: () -> Unit,
    onPreview: (CanvasAppScreen) -> Unit,
) {
    var selected by remember { mutableStateOf<CanvasAppScreen?>(null) }
    var written by remember { mutableStateOf<String?>(null) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f)
                .padding(12.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.canvas_app_map) + " (" + screens.size + ")",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.canvas_close)) }
                }
                val sel = selected
                if (sel != null) {
                    Text(sel.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                    Text(
                        text = sel.route.ifBlank { sel.sourceFile },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    if (sel.buttons.isNotEmpty()) {
                        Text(
                            text = sel.buttons.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    Row(modifier = Modifier.padding(top = 6.dp)) {
                        TextButton(onClick = { onPreview(sel) }) { Text(stringResource(R.string.canvas_preview)) }
                        TextButton(onClick = {
                            val out = File(workspaceDir, CanvasAppMap.CHANGE_REQUEST)
                            runCatching {
                                out.parentFile?.mkdirs()
                                out.writeText(
                                    CanvasAppMap.changeRequestMarkdown(
                                        sel,
                                        "Change request from the Live Canvas app map: " + sel.title,
                                        System.currentTimeMillis(),
                                    )
                                )
                            }
                            written = out.name
                        }) { Text(stringResource(R.string.canvas_apply)) }
                    }
                    written?.let {
                        Text(
                            text = stringResource(R.string.canvas_preview_only) + " · " + it,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    for (s in screens) {
                        Text(
                            text = s.title + (if (s.route.isNotBlank()) "  ·  " + s.route else ""),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selected = s; written = null }
                                .padding(vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
