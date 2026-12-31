package com.openminis.app.ui.git

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.openminis.app.git.GitConflicts

/**
 * [T-git-panel-conflict] Çakışma şeridi: Changes sekmesinin üstünde kırmızı
 * satır — "N çakışma — çöz". Dokununca [GitPanelConflictsDialog] açılır.
 */
@Composable
internal fun GitPanelConflictBanner(count: Int, onOpen: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            "⚠ $count çakışma — çöz",
            color = GitDelRed,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/**
 * Dosya başına seçim: bizimki · onlarınki · ikisi. "Hepsini …" düğmeleri tüm
 * çakışmalara aynı seçimi uygular. Seçim çağrıları [onResolve] / [onResolveAll]
 * üzerinden VM mutate kapısına gider; panel sonuçta yenilenir.
 */
@Composable
internal fun GitPanelConflictsDialog(
    conflicts: List<String>,
    onResolve: (String, GitConflicts.Choice) -> Unit,
    onResolveAll: (List<String>, GitConflicts.Choice) -> Unit,
    onDismiss: () -> Unit,
    // [T-git-04-arayuz] Yan yana görünüm için dosya metni okuyucu (varsayılan boş).
    readText: (String) -> String = { "" },
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Çakışmaları çöz (${conflicts.size})") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Her dosya için hangi tarafın kalacağını seç. Seçim dosyayı yeniden yazar ve stage'e ekler.",
                    style = MaterialTheme.typography.bodySmall,
                )
                conflicts.forEach { path ->
                    // [T-git-04-arayuz] Dosya başına yan yana görünüm aç/kapa.
                    var expanded by remember(path, conflicts.size) { mutableStateOf(false) }
                    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        Text(path, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { onResolve(path, GitConflicts.Choice.OURS) }) { Text("Bizimki") }
                            TextButton(onClick = { onResolve(path, GitConflicts.Choice.THEIRS) }) { Text("Onlarınki") }
                            TextButton(onClick = { onResolve(path, GitConflicts.Choice.BOTH) }) { Text("İkisi") }
                            TextButton(onClick = { expanded = !expanded }) {
                                Text(if (expanded) "Gizle" else "Yan yana")
                            }
                        }
                        if (expanded) {
                            val blocks = remember(path, expanded) { GitConflicts.parse(readText(path)) }
                            GitPanelConflictSideBySide(blocks)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Kapat") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onResolveAll(conflicts, GitConflicts.Choice.OURS) }) { Text("Hepsini bizimki") }
                TextButton(onClick = { onResolveAll(conflicts, GitConflicts.Choice.THEIRS) }) { Text("Hepsini onlarınki") }
            }
        },
    )
}

/** Şerit + diyalog durumunu birlikte yöneten küçük yardımcı (ekranda tek satır). */
@Composable
internal fun GitPanelConflictsHost(
    conflicts: List<String>,
    showDialog: Boolean,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    onResolve: (String, GitConflicts.Choice) -> Unit,
    onResolveAll: (List<String>, GitConflicts.Choice) -> Unit,
    readText: (String) -> String = { "" },
) {
    if (conflicts.isEmpty()) return
    GitPanelConflictBanner(conflicts.size, onOpen)
    if (showDialog) {
        GitPanelConflictsDialog(conflicts, onResolve, onResolveAll, onDismiss, readText)
    }
}
