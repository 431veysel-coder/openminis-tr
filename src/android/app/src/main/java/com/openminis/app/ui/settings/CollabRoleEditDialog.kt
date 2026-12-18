package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R

/**
 * Katalog rolü oluşturma / düzenleme penceresi.
 * MultiAgentSettingsScreen.kt'den çıkarıldı (dosya satır tavanı).
 */
@Composable
internal fun CollabRoleEditDialog(
    initial: com.openminis.app.tools.CollabRoles.Role?,
    onDismiss: () -> Unit,
    onSave: (com.openminis.app.tools.CollabRoles.Role) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val builtin = initial?.builtin == true
    // builtin roles are copied into a custom draft on tap; customs edit in place
    var name by remember(initial) { mutableStateOf(initial?.name ?: "") }
    var description by remember(initial) { mutableStateOf(initial?.description ?: "") }
    var prompt by remember(initial) { mutableStateOf(initial?.prompt ?: "") }
    var toolsCsv by remember(initial) { mutableStateOf(initial?.tools?.sorted()?.joinToString() ?: "") }
    val valid = name.isNotBlank() && prompt.isNotBlank()
    // [rol grafiği] Kategori, üst rol, alt ajanlar ve çoklu ajan bağlantıları.
    val link = remember(initial) {
        initial?.let { com.openminis.app.tools.CollabRoles.linkOf(it.name) }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (builtin) stringResource(R.string.ma_role_dialog_title_builtin) else if (initial == null) stringResource(R.string.ma_role_dialog_title_new) else stringResource(R.string.ma_role_dialog_title_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.ma_role_name_label)) },
                    singleLine = true,
                    readOnly = builtin,
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.ma_role_desc_label)) },
                    singleLine = true,
                )
                if (link != null) {
                    Text(
                        text = buildString {
                            append(stringResource(R.string.ma_role_link_category)).append(": ").append(link.category)
                            link.parent?.let { append("\n").append(stringResource(R.string.ma_role_link_parent)).append(": @").append(it) }
                            if (link.subAgents.isNotEmpty()) {
                                append("\n").append(stringResource(R.string.ma_role_link_subagents)).append(": ")
                                    .append(link.subAgents.joinToString(", "))
                            }
                            if (link.collaborators.isNotEmpty()) {
                                append("\n").append(stringResource(R.string.ma_role_link_collaborators)).append(": ")
                                    .append(link.collaborators.joinToString(", ") { "@$it" })
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text(stringResource(R.string.ma_role_prompt_label)) },
                    minLines = 4,
                    maxLines = 8,
                )
                OutlinedTextField(
                    value = toolsCsv,
                    onValueChange = { toolsCsv = it },
                    label = { Text(stringResource(R.string.ma_role_tools_label)) },
                    minLines = 2,
                    maxLines = 3,
                )
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text(stringResource(R.string.ma_role_delete), color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val toolSet = toolsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                onSave(
                    com.openminis.app.tools.CollabRoles.Role(
                        name = name.trim(),
                        description = description.trim(),
                        prompt = prompt.trim(),
                        tools = if (toolSet.isEmpty()) com.openminis.app.tools.CollabRoles.ALL.first().tools else toolSet,
                        builtin = false,
                    ),
                )
            }) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
