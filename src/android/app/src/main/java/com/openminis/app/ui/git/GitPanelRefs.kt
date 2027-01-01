package com.openminis.app.ui.git

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.openminis.app.git.GitHostRepoRefs

/**
 * [T-git-03-refs] Refs sekmesi — dal · etiket · uzak · stash tek listede.
 *
 * Okuma: `state.branches`, `state.stashes`, `state.remote`; etiketler
 * `GitHostRepoRefs.tags(hostDir)` (küçük senkron okuma, `remember(tick)` ile
 * tazelenir). Eylemler VM `mutate` kapısından geçer: dal değiştir, dal aç,
 * etiket oluştur, uzak adresi yaz, fetch, stash uygula/sil.
 */
@Composable
internal fun GitPanelRefs(state: GitPanelState, viewModel: GitPanelViewModel) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    // [T-git-04-arayuz] Etiket oluştur + uzak adres yazma formları.
    var tagName by remember { mutableStateOf("") }
    var tagMessage by remember { mutableStateOf("") }
    var remoteUrl by remember(state.remote) { mutableStateOf("") }
    var remoteEditing by remember { mutableStateOf(false) }
    val tags = remember(tick, state.branches, state.busy) {
        val dir = viewModel.hostDir
        if (dir == null) emptyList() else runCatching { GitHostRepoRefs.tags(dir) }.getOrDefault(emptyList())
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Uzak depo", fontWeight = FontWeight.Medium)
                    Text(state.remote ?: "(uzak yok)", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { viewModel.fetchRemote() }) { Text("Fetch") }
                        OutlinedButton(onClick = { remoteEditing = !remoteEditing }) {
                            Text(if (remoteEditing) "Vazgeç" else "Adresi yaz")
                        }
                    }
                    if (remoteEditing) {
                        OutlinedTextField(
                            value = remoteUrl,
                            onValueChange = { remoteUrl = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Uzak adres (https://, ssh://, git@host:yol)") },
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                enabled = remoteUrl.isNotBlank() && !state.busy,
                                onClick = {
                                    viewModel.setRemoteUrl(remoteUrl.trim())
                                    remoteEditing = false
                                    remoteUrl = ""
                                    tick++
                                },
                            ) { Text("Kaydet") }
                        }
                    }
                }
            }
        }
        item {
            Text("Dallar (${state.branches.size})", fontWeight = FontWeight.Medium)
        }
        items(state.branches) { b ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (b.isCurrent) "● " else "") + b.name,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (b.upstream != null) {
                        Text("→ ${b.upstream}", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (!b.isCurrent) {
                    TextButton(onClick = { viewModel.switchBranch(b.name) }) { Text("Geç") }
                }
            }
        }
        item {
            Text("Etiketler (${tags.size})", fontWeight = FontWeight.Medium)
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = tagName,
                    onValueChange = { tagName = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Yeni etiket adı") },
                )
                OutlinedTextField(
                    value = tagMessage,
                    onValueChange = { tagMessage = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Not (isteğe bağlı)") },
                )
                OutlinedButton(
                    enabled = tagName.isNotBlank() && !state.busy,
                    onClick = {
                        val name = tagName.trim()
                        val msg = tagMessage.trim()
                        viewModel.createTag(name, msg)
                        tagName = ""
                        tagMessage = ""
                        tick++
                    },
                ) { Text("Etiket oluştur") }
            }
        }
        if (tags.isEmpty()) {
            item { Text("Etiket yok.", style = MaterialTheme.typography.bodySmall) }
        }
        items(tags) { t ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(t.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(t.target, style = MaterialTheme.typography.labelSmall)
            }
        }
        item {
            Text("Stash (${state.stashes.size})", fontWeight = FontWeight.Medium)
        }
        if (state.stashes.isEmpty()) {
            item { Text("Stash yok.", style = MaterialTheme.typography.bodySmall) }
        }
        items(state.stashes) { s ->
            Text("stash@{${s.index}} · ${s.subject}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** [T-git-04-arayuz] Undo şeridinin görünür kalma süresi (10 sn). */
internal const val UNDO_STRIP_VISIBLE_MS = 10_000L

/**
 * [T-git-03-refs] Undo şeridi — son yıkıcı işlem kaydı varsa gösterilir.
 * `GitUndo.describe` tek satır özet verir; "Geri al" `git_panel` aracındaki
 * `undo` ile aynı yolu (`GitHostRepoMutate.undo`) VM üzerinden çağırır.
 */
@Composable
internal fun GitPanelUndoStrip(state: GitPanelState, viewModel: GitPanelViewModel) {
    val dir = viewModel.hostDir ?: return
    val entry = remember(state.notice, state.busy) {
        runCatching { com.openminis.app.git.GitUndo.last(dir) }.getOrNull()
    } ?: return
    // [T-git-04-arayuz] Şerit 10 sn sonra kendiliğinden gizlenir; yeni yıkıcı
    // işlem (entry.id değişimi) sayacı sıfırlar.
    var visible by remember(entry.id) { mutableStateOf(true) }
    androidx.compose.runtime.LaunchedEffect(entry.id) {
        kotlinx.coroutines.delay(UNDO_STRIP_VISIBLE_MS)
        visible = false
    }
    if (!visible) return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "↩ ${com.openminis.app.git.GitUndo.describe(entry)}",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { viewModel.undoLast() }) { Text("Geri al") }
    }
}
