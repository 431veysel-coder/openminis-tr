package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.tools.SubAgentType
import com.openminis.app.tools.SubAgentTypeStore

/**
 * Alt ajan ön ayarları ekranı:
 *  - [SubAgentTypeStore.builtins] ön ayarları (Kâşif, İncelemeci, Kodlayıcı,
 *    Araştırmacı, Kod Denetçisi, Çözüm Planlayıcısı, Kaynak Araştırması,
 *    Hata Yeniden Üretme, Özetleyici) + kullanıcının düzenlediği kopyalar.
 *  - Açıklama, sistem istemi ve araç izin listesi düzenlenebilir; kayıt
 *    [SubAgentTypeStore.save] ile kalıcıdır.
 *  - Araç kapsamı (salt okunur / yazma) ve tür (kind) salt okunur gösterilir:
 *    bunlar ön ayarın güvenlik sınırıdır, metin kutusundan değişmez.
 */
@Composable
fun SubAgentPresetsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var version by remember { mutableStateOf(0) }
    var presets by remember { mutableStateOf<List<SubAgentType>>(emptyList()) }
    var editing by remember { mutableStateOf<SubAgentType?>(null) }

    LaunchedEffect(version) {
        presets = SubAgentTypeStore.load(context)
    }

    SettingsScaffold(
        title = stringResource(R.string.subagent_presets_title),
        onBack = onBack,
    ) {
        SettingsSection(
            header = stringResource(R.string.subagent_presets_header),
            footer = stringResource(R.string.subagent_presets_footer),
        ) {
            presets.forEachIndexed { index, preset ->
                SettingsRow(
                    title = preset.name + " · " +
                        stringResource(
                            if (preset.toolScope == com.openminis.app.tools.SCOPE_WRITE) {
                                R.string.subagent_presets_scope_write
                            } else {
                                R.string.subagent_presets_scope_readonly
                            },
                        ),
                    subtitle = preset.description,
                    showChevron = true,
                    onClick = { editing = preset },
                    showDivider = index < presets.lastIndex,
                )
            }
        }
    }

    val current = editing
    if (current != null) {
        SubAgentPresetEditDialog(
            initial = current,
            onDismiss = { editing = null },
            onSave = { saved ->
                val next = presets.map { if (it.name == saved.name) saved else it }
                SubAgentTypeStore.save(context, next)
                editing = null
                version++
            },
        )
    }
}

@Composable
private fun SubAgentPresetEditDialog(
    initial: SubAgentType,
    onDismiss: () -> Unit,
    onSave: (SubAgentType) -> Unit,
) {
    var description by remember(initial) { mutableStateOf(initial.description) }
    var systemPrompt by remember(initial) { mutableStateOf(initial.systemPrompt) }
    var toolsCsv by remember(initial) { mutableStateOf(initial.toolNames.joinToString(", ")) }
    val valid = systemPrompt.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(initial.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = buildString {
                        append(stringResource(R.string.subagent_presets_kind_label)).append(": ").append(initial.kind)
                        append(" · ")
                        append(stringResource(R.string.subagent_presets_scope_label)).append(": ")
                        append(
                            stringResource(
                                if (initial.toolScope == com.openminis.app.tools.SCOPE_WRITE) {
                                    R.string.subagent_presets_scope_write
                                } else {
                                    R.string.subagent_presets_scope_readonly
                                },
                            ),
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.ma_role_desc_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    label = { Text(stringResource(R.string.ma_role_prompt_label)) },
                    minLines = 4,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = toolsCsv,
                    onValueChange = { toolsCsv = it },
                    label = { Text(stringResource(R.string.ma_role_tools_label)) },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val tools = toolsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                onSave(
                    initial.copy(
                        description = description.trim(),
                        systemPrompt = systemPrompt.trim(),
                        toolNames = tools.ifEmpty { initial.toolNames },
                    ),
                )
            }) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}
