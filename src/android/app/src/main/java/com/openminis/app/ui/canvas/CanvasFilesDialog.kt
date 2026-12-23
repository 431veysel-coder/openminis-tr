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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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
    var showNewProject by remember { mutableStateOf(false) }
    var newProjectName by remember { mutableStateOf("") }
    var showGit by remember { mutableStateOf(false) }
    var gitOutput by remember { mutableStateOf("") }
    var gitLoading by remember { mutableStateOf(false) }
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
                // New web project button
                TextButton(
                    onClick = { showNewProject = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                ) {
                    Text(stringResource(R.string.canvas_new_web_project))
                }
                // Git button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = { showGit = true; gitOutput = ""; loadGitStatus() }) {
                        Text("Git Status")
                    }
                    TextButton(onClick = { gitOutput = ""; loadGitDiff() }) {
                        Text("Git Diff")
                    }
                    TextButton(onClick = { gitOutput = ""; loadGitLog() }) {
                        Text("Git Log")
                    }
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
    // New web project dialog
    if (showNewProject) {
        AlertDialog(
            onDismissRequest = { showNewProject = false; newProjectName = "" },
            title = { Text("Yeni web projesi oluştur") },
            text = {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    OutlinedTextField(
                        value = newProjectName,
                        onValueChange = { newProjectName = it },
                        label = { Text("Proje adı (örn. portfolio, blog, app)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = newProjectName.trim()
                    if (name.isNotBlank() && name.matches(Regex("^[a-z0-9-]+$"))) {
                        val entryRel = CanvasPathGuard.siteEntry(name)
                        entryRel?.let { rel ->
                            val resolved = CanvasPathGuard.resolve(projectDir, rel)
                            resolved?.let { r ->
                                r.host.parentFile?.mkdirs()
                                runCatching { r.host.writeText(CanvasPromptBuilder.templateHtml(name)) }
                                showNewProject = false
                                newProjectName = ""
                                // Refresh file list by re-querying
                            }
                        }
                    }
                }) { Text("Oluştur") }
            },
            dismissButton = {
                TextButton(onClick = { showNewProject = false; newProjectName = "" }) { Text("İptal") }
            },
        )
    }
    // Git dialog
    if (showGit) {
        AlertDialog(
            onDismissRequest = { showGit = false },
            title = { Text("Git: $projectRelative") },
            text = {
                Column(modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState())
                ) {
                    if (gitLoading) {
                        Text("Yükleniyor...", modifier = Modifier.padding(vertical = 16.dp))
                    } else if (gitOutput.isNotBlank()) {
                        Text(
                            text = gitOutput,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    } else {
                        Text("Git çıktısı yok", modifier = Modifier.padding(vertical = 16.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val scope = rememberCoroutineScope()
                    scope.launch { commitGit() }
                }) { Text("Commit All") }
            },
            dismissButton = {
                TextButton(onClick = { showGit = false }) { Text("Kapat") }
            },
        )
    }
}

// Git helper functions
fun loadGitStatus() {
    gitLoading = true
    val scope = rememberCoroutineScope()
    scope.launch {
        val res = CanvasGit.status(projectRelative)
        gitOutput = "Exit: ${res.exitCode}\n\n${res.output}\n\n${res.error}"
        gitLoading = false
    }
}

fun loadGitDiff() {
    gitLoading = true
    val scope = rememberCoroutineScope()
    scope.launch {
        val res = CanvasGit.diff(projectRelative)
        gitOutput = "Exit: ${res.exitCode}\n\n${res.output}\n\n${res.error}"
        gitLoading = false
    }
}

fun loadGitLog() {
    gitLoading = true
    val scope = rememberCoroutineScope()
    scope.launch {
        val res = CanvasGit.log(projectRelative)
        gitOutput = "Exit: ${res.exitCode}\n\n${res.output}\n\n${res.error}"
        gitLoading = false
    }
}

fun commitGit() {
    gitLoading = true
    val scope = rememberCoroutineScope()
    scope.launch {
        val res = CanvasGit.commit(projectRelative, "Canvas update: ${java.time.Instant.now()}")
        gitOutput = "Exit: ${res.exitCode}\n\n${res.output}\n\n${res.error}"
        gitLoading = false
    }
}
