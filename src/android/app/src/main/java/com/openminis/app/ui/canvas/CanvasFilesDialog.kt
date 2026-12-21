package com.openminis.app.ui.canvas

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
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
 * [T-live-canvas-v2] Dosya ağacı çekmecesi: proje klasörünü listeler, dosyaya
 * dokununca satır içi metin önizlemesi gösterir ve "ajanı düzenlet" kısayolu
 * sunar. Okuma [CanvasPathGuard.normalizeRelative] + [CanvasFileTree] ile
 * proje köküne sınırlıdır.
 */
@Composable
fun CanvasFilesDialog(
    projectDir: File,
    projectRelative: String,
    onDismiss: () -> Unit,
    onEditRequest: (String) -> Unit,
) {
    var selected by remember { mutableStateOf<String?>(null) }
    val files = remember(projectDir.absolutePath) { CanvasFileTree.list(projectDir) }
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.canvas_files) + " · " + projectRelative,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.canvas_close)) }
                }
                val preview = selected?.let { CanvasFileTree.previewText(projectDir, it) }
                if (selected != null) {
                    Text(
                        text = selected.orEmpty(),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Text(
                        text = preview ?: stringResource(R.string.canvas_file_preview),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 6.dp),
                    )
                    TextButton(onClick = {
                        val rel = selected.orEmpty()
                        onDismiss()
                        onEditRequest(rel)
                    }) { Text(stringResource(R.string.canvas_file_edit)) }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (files.isEmpty()) {
                        Text(stringResource(R.string.canvas_file_preview))
                    }
                    for (rel in files) {
                        Text(
                            text = rel,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selected = rel }
                                .padding(vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
