package com.openminis.app.ui.git

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * [T-git-command-center] Yıkıcı eylem onay diyaloğu (tek tip): başlık = eylem adı,
 * gövde = uyarı satırı + üretilecek komut. Onay → `confirmPending()`, vazgeç → `cancelPending()`.
 */
@Composable
internal fun GitActionConfirmDialog(viewModel: GitPanelViewModel) {
    val pending by viewModel.command.pendingConfirmation.collectAsStateWithLifecycle()
    val spec = pending ?: return
    val previewArgs = com.openminis.app.git.GitCommandCenter.actionArgs(spec.id)
    AlertDialog(
        onDismissRequest = { viewModel.command.cancelPending() },
        title = { Text(spec.title) },
        text = {
            Column {
                if (spec.warning.isNotBlank()) {
                    Text(spec.warning, style = MaterialTheme.typography.bodyMedium)
                }
                if (previewArgs != null) {
                    Text(
                        "git " + previewArgs.joinToString(" "),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { viewModel.command.confirmPending() }) { Text("Onayla") }
        },
        dismissButton = {
            TextButton(onClick = { viewModel.command.cancelPending() }) { Text("Vazgeç") }
        },
    )
}

/**
 * [T-git-command-center] İşlem günlüğü (son 50 komut, kimlik bilgileri maskeli) —
 * başlıktaki "Günlük" satırının açılır içeriği.
 */
@Composable
internal fun GitJournalList(viewModel: GitPanelViewModel, modifier: Modifier = Modifier) {
    val journal by viewModel.command.journal.collectAsStateWithLifecycle()
    if (journal.isEmpty()) {
        Text(
            "Henüz komut yok.",
            style = MaterialTheme.typography.bodySmall,
            modifier = modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        return
    }
    Column(modifier = modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        journal.asReversed().forEach { line ->
            Text(line, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
    }
}

/**
 * [T-git-command-center] Yarıda kalan işlem etiketi + devam/iptal satırı.
 * Etiket yoksa hiçbir şey çizmez.
 */
@Composable
internal fun GitInProgressBanner(viewModel: GitPanelViewModel) {
    val label by viewModel.command.inProgress.collectAsStateWithLifecycle()
    val l = label ?: return
    val cmds = com.openminis.app.git.GitCommandCenter.continueCommands(l) ?: return
    androidx.compose.foundation.layout.Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(l, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
        Text(cmds.first, style = MaterialTheme.typography.bodySmall)
        Text(cmds.second, style = MaterialTheme.typography.bodySmall)
        androidx.compose.foundation.layout.Row {
            TextButton(onClick = { viewModel.command.runRaw(cmds.first) }) { Text("Devam") }
            TextButton(onClick = { viewModel.command.runRaw(cmds.second) }) { Text("İptal") }
        }
    }
}

/**
 * [T-git-command-center] Komut menüsü: katalogdaki tüm eylemler (yıkıcılar
 * dahil) tek listede. Dokunulunca `runAction` çağrılır — yıkıcıysa onay
 * diyaloğu devreye girer, bu ekran komut çalıştırmaz.
 */
@Composable
internal fun GitActionMenuDialog(viewModel: GitPanelViewModel, onDismiss: () -> Unit) {
    val actions = com.openminis.app.git.GitCommandCenter.ACTIONS
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Git komutları") },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                items(actions) { a ->
                    androidx.compose.material3.TextButton(
                        onClick = {
                            onDismiss()
                            viewModel.command.runAction(a.id, arg = null)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            if (a.destructive) "${a.title} ⚠" else a.title,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Kapat") } },
    )
}
