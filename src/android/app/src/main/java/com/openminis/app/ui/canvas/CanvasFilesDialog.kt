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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.openminis.app.R
import kotlinx.coroutines.launch
import java.io.File

/**
 * [T-live-canvas-v2] Dosya ağacı çekmecesi: proje klasörünü listeler, dosyaya
 * dokununca satır içi metin önizlemesi gösterir ve "ajanı düzenlet" kısayolu
 * sunar. Okuma [CanvasPathGuard.normalizeRelative] + [CanvasFileTree] ile
 * proje köküne sınırlıdır.
 *
 * [T-live-canvas-git] Git butonları guest shell'de [CanvasGit] üzerinden
 * çalışır; `sessionId` ve `workspaceDir` bu yüzden parametredir.
 */
@Composable
fun CanvasFilesDialog(
    sessionId: String,
    workspaceDir: File,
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
    var filesVersion by remember { mutableIntStateOf(0) }
    val files = remember(projectDir.absolutePath, filesVersion) { CanvasFileTree.list(projectDir) }
    val scope = rememberCoroutineScope()

    fun runGit(block: suspend () -> CanvasGit.Result) {
        gitLoading = true
        gitOutput = ""
        scope.launch {
            val res = runCatching { block() }.getOrElse { CanvasGit.Result(1, it.message ?: "git error") }
            gitOutput = "Exit: ${res.exitCode}\n\n${res.output}"
            gitLoading = false
        }
    }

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
                // Yeni web projesi (sites/<ad>/index.html)
                TextButton(
                    onClick = { showNewProject = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                ) {
                    Text(stringResource(R.string.canvas_new_web_project))
                }
                // Git
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = {
                        showGit = true
                        runGit { CanvasGit.status(sessionId, projectRelative) }
                    }) { Text(stringResource(R.string.canvas_git_status)) }
                    TextButton(onClick = {
                        showGit = true
                        runGit { CanvasGit.diff(sessionId, projectRelative) }
                    }) { Text(stringResource(R.string.canvas_git_diff)) }
                    TextButton(onClick = {
                        showGit = true
                        runGit { CanvasGit.log(sessionId, projectRelative) }
                    }) { Text(stringResource(R.string.canvas_git_log)) }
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
    // Yeni web projesi dialogu
    if (showNewProject) {
        AlertDialog(
            onDismissRequest = { showNewProject = false; newProjectName = "" },
            title = { Text(stringResource(R.string.canvas_new_web_project)) },
            text = {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    OutlinedTextField(
                        value = newProjectName,
                        onValueChange = { newProjectName = it },
                        label = { Text(stringResource(R.string.canvas_new_project_name)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = newProjectName.trim().lowercase()
                    if (name.isNotBlank() && name.matches(Regex("^[a-z0-9-]+$"))) {
                        val entryRel = CanvasPathGuard.siteEntry(name)
                        val resolved = entryRel?.let { CanvasPathGuard.resolve(workspaceDir, it) }
                        if (resolved != null) {
                            resolved.host.parentFile?.mkdirs()
                            runCatching { resolved.host.writeText(CanvasPromptBuilder.templateHtml(name)) }
                            filesVersion++
                            showNewProject = false
                            newProjectName = ""
                        }
                    }
                }) { Text(stringResource(R.string.canvas_add)) }
            },
            dismissButton = {
                TextButton(onClick = { showNewProject = false; newProjectName = "" }) {
                    Text(stringResource(R.string.canvas_cancel))
                }
            },
        )
    }
    // Git dialogu
    if (showGit) {
        AlertDialog(
            onDismissRequest = { showGit = false },
            title = { Text("Git · $projectRelative") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (gitLoading) {
                        Text(stringResource(R.string.canvas_git_loading), modifier = Modifier.padding(vertical = 16.dp))
                    } else if (gitOutput.isNotBlank()) {
                        Text(
                            text = gitOutput,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    } else {
                        Text(stringResource(R.string.canvas_history_empty), modifier = Modifier.padding(vertical = 16.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    runGit {
                        CanvasGit.commit(
                            sessionId,
                            projectRelative,
                            "Canvas update: ${java.time.Instant.now()}",
                        )
                    }
                }) { Text(stringResource(R.string.canvas_git_commit)) }
            },
            dismissButton = {
                TextButton(onClick = { showGit = false }) {
                    Text(stringResource(R.string.canvas_close))
                }
            },
        )
    }
}