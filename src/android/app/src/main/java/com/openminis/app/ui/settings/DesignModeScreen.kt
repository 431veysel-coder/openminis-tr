package com.openminis.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.R
import com.openminis.app.uipatch.UiPatch
import com.openminis.app.uipatch.UiPatchStore

/**
 * [T-design-mode] Düzenleme / tasarım modu.
 *
 * "Ekrana içerik ekleme, düzenleme, yerini değiştirme" işlerinin tek ekranı.
 * [UiPatchStore] üzerindeki yamaları listeler: her satır açılıp kapatılabilir,
 * yukarı/aşağı taşınabilir (order değişir), düzenlenebilir ve silinebilir;
 * "içerik ekle" ile yeni çip/banner/not/bölüm eklenir. APK yeniden derlenmez —
 * değişiklikler anında ilgili ekranın bir sonraki çiziminde görünür.
 */
@Composable
internal fun DesignModeScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var screen by remember { mutableStateOf("chat") }
    var version by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<UiPatch?>(null) }
    var creating by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { UiPatchStore.ensureLoaded(context) }
    val all by UiPatchStore.patches.collectAsStateWithLifecycle()
    val shown = remember(all, screen, version) { all.filter { it.screen == screen || it.screen == "*" }.sortedBy { it.order } }

    SettingsScaffold(title = stringResource(R.string.design_mode_title), onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.design_mode_subtitle),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
            )

            // Ekran seçici
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (s in listOf("chat", "git", "settings", "team", "*")) {
                    FilterChip(
                        selected = screen == s,
                        onClick = { screen = s },
                        label = {
                            Text(
                                text = when (s) {
                                    "chat" -> stringResource(R.string.design_mode_screen_chat)
                                    "git" -> stringResource(R.string.design_mode_screen_git)
                                    "settings" -> stringResource(R.string.design_mode_screen_settings)
                                    "team" -> stringResource(R.string.design_mode_screen_team)
                                    else -> stringResource(R.string.design_mode_screen_all)
                                },
                                fontSize = 12.sp,
                            )
                        },
                    )
                }
            }

            TextButton(onClick = { creating = true }) {
                Text(stringResource(R.string.design_mode_add))
            }

            if (shown.isEmpty()) {
                Text(
                    text = stringResource(R.string.design_mode_empty),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }

            shown.forEachIndexed { index, patch ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .clickable { editing = patch },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
                        Text(
                            text = patch.label.ifBlank { patch.kind },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${patch.kind} · ${patch.action} · #${patch.order}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = {
                        val list = all.sortedBy { it.order }
                        val idx = list.indexOfFirst { it.id == patch.id }
                        if (index > 0 && idx > 0) {
                            val prev = list[idx - 1]
                            UiPatchStore.add(context, patch.copy(order = prev.order))
                            UiPatchStore.add(context, prev.copy(order = patch.order))
                            version++
                        }
                    }, enabled = index > 0) { Text("↑") }
                    TextButton(onClick = {
                        val list = all.sortedBy { it.order }
                        val idx = list.indexOfFirst { it.id == patch.id }
                        if (idx >= 0 && idx < list.size - 1) {
                            val next = list[idx + 1]
                            UiPatchStore.add(context, patch.copy(order = next.order))
                            UiPatchStore.add(context, next.copy(order = patch.order))
                            version++
                        }
                    }, enabled = index < shown.size - 1) { Text("↓") }
                    Switch(
                        checked = patch.enabled,
                        onCheckedChange = {
                            UiPatchStore.setEnabled(context, patch.id, it)
                            version++
                        },
                    )
                    TextButton(onClick = {
                        UiPatchStore.remove(context, patch.id)
                        version++
                    }) { Text(stringResource(R.string.design_mode_delete)) }
                }
            }

            // [T-design-mode-texts] Metin geçersiz kılma (uiText): herhangi bir
            // yazıyı derlemeden değiştir. Anahtar = string kaynak adı (ör. git_panel_changes).
            val texts by UiPatchStore.texts.collectAsStateWithLifecycle()
            Text(
                text = stringResource(R.string.design_mode_texts_title),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 6.dp),
            )
            var newKey by remember { mutableStateOf("") }
            var newVal by remember { mutableStateOf("") }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = newKey, onValueChange = { newKey = it }, singleLine = true,
                    modifier = Modifier.weight(1f),
                    label = { Text(stringResource(R.string.design_mode_texts_key), fontSize = 11.sp) },
                )
                OutlinedTextField(
                    value = newVal, onValueChange = { newVal = it }, singleLine = true,
                    modifier = Modifier.weight(1f),
                    label = { Text(stringResource(R.string.design_mode_texts_value), fontSize = 11.sp) },
                )
                TextButton(
                    onClick = {
                        if (newKey.isNotBlank() && newVal.isNotBlank()) {
                            UiPatchStore.setText(context, newKey.trim(), newVal.trim())
                            newKey = ""; newVal = ""
                            version++
                        }
                    },
                ) { Text(stringResource(R.string.design_mode_texts_add)) }
            }
            if (texts.isEmpty()) {
                Text(
                    text = stringResource(R.string.design_mode_texts_empty),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                )
            }
            texts.forEach { (k, v) ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(k, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(v.take(80), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                    TextButton(onClick = {
                        UiPatchStore.clearText(context, k)
                        version++
                    }) { Text(stringResource(R.string.design_mode_delete)) }
                }
            }
        }
    }

    if (creating || editing != null) {
        val base = editing
        DesignPatchDialog(
            initial = base,
            screen = screen,
            onDismiss = { creating = false; editing = null },
            onSave = { p ->
                UiPatchStore.add(context, p)
                creating = false; editing = null
                version++
            },
        )
    }
}

@Composable
private fun DesignPatchDialog(
    initial: UiPatch?,
    screen: String,
    onDismiss: () -> Unit,
    onSave: (UiPatch) -> Unit,
) {
    var label by remember { mutableStateOf(initial?.label ?: "") }
    var body by remember { mutableStateOf(initial?.body ?: "") }
    var value by remember { mutableStateOf(initial?.value ?: "") }
    var kind by remember { mutableStateOf(initial?.kind ?: "note") }
    var action by remember { mutableStateOf(initial?.action ?: "none") }
    var color by remember { mutableStateOf(initial?.color ?: "default") }
    var order by remember { mutableStateOf((initial?.order ?: 100).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (initial == null) stringResource(R.string.design_mode_add)
                else stringResource(R.string.design_mode_edit),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(label = { Text(stringResource(R.string.design_mode_label)) }, value = label, onValueChange = { label = it }, singleLine = true)
                OutlinedTextField(label = { Text(stringResource(R.string.design_mode_body)) }, value = body, onValueChange = { body = it }, maxLines = 3)
                OutlinedTextField(label = { Text(stringResource(R.string.design_mode_value)) }, value = value, onValueChange = { value = it }, singleLine = true)
                OutlinedTextField(label = { Text(stringResource(R.string.design_mode_order)) }, value = order, onValueChange = { order = it.filter { ch -> ch.isDigit() } }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (k in listOf("note", "banner", "chip", "section")) {
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k, fontSize = 11.sp) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (a in listOf("none", "prompt", "route", "url", "copy")) {
                        FilterChip(selected = action == a, onClick = { action = a }, label = { Text(a, fontSize = 11.sp) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in UiPatch.COLORS) {
                        FilterChip(selected = color == c, onClick = { color = c }, label = { Text(c, fontSize = 11.sp) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val p = (initial ?: UiPatch(
                    id = "", screen = screen, kind = kind, label = label.trim(),
                    icon = "spark", action = action, value = value.trim(),
                )).copy(
                    screen = screen, kind = kind, label = label.trim(), body = body,
                    action = action, value = value.trim(), color = color,
                    order = order.toIntOrNull() ?: 100,
                )
                onSave(p)
            }, enabled = label.isNotBlank()) { Text(stringResource(R.string.design_mode_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.design_mode_cancel)) }
        },
    )
}
