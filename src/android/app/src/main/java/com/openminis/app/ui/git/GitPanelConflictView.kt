package com.openminis.app.ui.git

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.openminis.app.git.GitConflicts

/**
 * [T-git-04-arayuz] Çakışma diyaloğunun **yan yana (3 yönlü)** görünümü.
 *
 * `GitConflicts.parse` bloklarını iki sütunda gösterir: sol "bizimki (ours)",
 * sağ "onlarınki (theirs)". Bloklar olduğu gibi (kırpılmadan) basılır —
 * `GitPanelTool.conflict_show` da artık metni 2000 karakterde kesmiyor.
 */
@Composable
internal fun GitPanelConflictSideBySide(blocks: List<GitConflicts.Block>) {
    if (blocks.isEmpty()) {
        Text(
            "Çakışma bloğu bulunamadı (dosya çözülmüş olabilir).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        blocks.forEachIndexed { i, b ->
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "Blok ${i + 1} · satır ${b.startLine}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ConflictSideColumn(
                        title = "Bizimki (ours)",
                        body = b.ours,
                        modifier = Modifier.weight(1f),
                    )
                    ConflictSideColumn(
                        title = "Onlarınki (theirs)",
                        body = b.theirs,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ConflictSideColumn(title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            title,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = GitDelRed,
        )
        Text(
            body.ifBlank { "(boş)" },
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
        )
    }
}
