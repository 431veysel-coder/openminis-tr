package com.openminis.app.ui.canvas

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.openminis.app.R
import java.io.File

/**
 * [T-live-canvas-v2] Değişiklik geçmişi dialogu — arama kutusu ile.
 * Tuval ekranından ayrıldı (dosya boyutu tavanı).
 */
@Composable
fun CanvasHistoryDialog(workspaceDir: File, onDismiss: () -> Unit) {
    var historyQuery by remember { mutableStateOf("") }
    val rows = remember(historyQuery) { CanvasChangeHistory.read(workspaceDir, 50, historyQuery) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.canvas_history)) },
        text = {
            Column(modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = historyQuery,
                    onValueChange = { historyQuery = it },
                    label = { Text(stringResource(R.string.canvas_history_search)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    singleLine = true,
                )
                if (rows.isEmpty()) {
                    Text(stringResource(R.string.canvas_history_empty), modifier = Modifier.padding(vertical = 16.dp))
                }
                for (r in rows) {
                    Text(
                        text = r.file + " · " + r.prompt.replace("\n", " ").take(120),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.canvas_close)) }
        },
    )
}

/**
 * [T-live-canvas-v2] WebView konsol hataları dialogu.
 */
@Composable
fun CanvasConsoleDialog(errors: List<String>, onDismiss: () -> Unit, onClear: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.canvas_console_title)) },
        text = {
            Column(modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
            ) {
                if (errors.isEmpty()) {
                    Text(stringResource(R.string.canvas_console_empty), modifier = Modifier.padding(vertical = 16.dp))
                }
                for (err in errors) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.canvas_close)) }
        },
        dismissButton = {
            TextButton(onClick = { onClear(); onDismiss() }) {
                Text(stringResource(R.string.canvas_console_clear_close))
            }
        },
    )
}