package com.openminis.app.ui.miniapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.openminis.app.miniapp.MiniAppLiveAssist
import kotlinx.coroutines.launch

/**
 * [T-miniapp-live] Mini uygulama CANLI DESTEK paneli.
 *
 * "Canlı destek" açıkken seçilen model(ler) uygulamanın HTML'ini görür,
 * talimatla düzenler ve kaydettiği anda görüntüleyici **otomatik yenilenir**
 * (`AssistState.version` → viewer reload). Roller: plan / tasarım / kodlama /
 * uygulama — her role ayrı model atanabilir (ayrı sayfa yerine burada seçim).
 */
@Composable
internal fun MiniAppLiveSheet(
    appId: String,
    appName: String,
    onDismiss: () -> Unit,
    onApplied: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by MiniAppLiveAssist.state.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    var enabled by remember { mutableStateOf(true) }
    var roleModels by remember { mutableStateOf(MiniAppLiveAssist.roleModels(context)) }
    var pickRole by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.miniapp_live_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.miniapp_live_enable), fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.miniapp_live_enable_hint, appName),
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }

                Text(stringResource(R.string.miniapp_live_roles), fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                MiniAppLiveAssist.ROLES.forEach { role ->
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(role.label, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(
                            text = roleModels[role.id]?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.miniapp_live_model_default),
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { pickRole = role.id }) {
                            Text(stringResource(R.string.miniapp_live_pick), fontSize = 11.sp)
                        }
                    }
                }

                if (enabled) {
                    OutlinedTextField(
                        value = input, onValueChange = { input = it }, maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.miniapp_live_instruction), fontSize = 11.sp) },
                        enabled = !state.busy,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            enabled = !state.busy && input.isNotBlank(),
                            onClick = {
                                val text = input.trim()
                                input = ""
                                scope.launch {
                                    MiniAppLiveAssist.edit(context, appId, text)
                                        .onSuccess { onApplied() }
                                }
                            },
                        ) { Text(stringResource(R.string.miniapp_live_apply)) }
                        TextButton(
                            enabled = !state.busy && input.isNotBlank(),
                            onClick = {
                                val text = input.trim()
                                input = ""
                                scope.launch {
                                    MiniAppLiveAssist.redesign(context, appId, text)
                                        .onSuccess { onApplied() }
                                }
                            },
                        ) { Text(stringResource(R.string.miniapp_live_redesign)) }
                    }
                }

                if (state.busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(
                                R.string.miniapp_live_working,
                                state.role.ifBlank { "…" },
                            ),
                            fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
                state.caption.takeIf { it.isNotBlank() }?.let {
                    Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                }
                state.lastError?.let {
                    Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                }
                if (state.history.isNotEmpty()) {
                    Text(stringResource(R.string.miniapp_live_history), fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(state.history.joinToString("\n") { "• $it" }, fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.miniapp_scripts_close)) }
        },
    )

    val r = pickRole
    if (r != null) {
        val app = context.applicationContext as? com.openminis.app.MinisApp
        val entries = app?.providerRepository?.allVisibleEntries().orEmpty()
        AlertDialog(
            onDismissRequest = { pickRole = null },
            title = { Text(stringResource(R.string.miniapp_live_pick_title, r)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    TextButton(onClick = {
                        MiniAppLiveAssist.setRoleModel(context, r, null)
                        roleModels = MiniAppLiveAssist.roleModels(context)
                        pickRole = null
                    }) { Text(stringResource(R.string.miniapp_live_model_default)) }
                    entries.take(20).forEach { e ->
                        TextButton(onClick = {
                            MiniAppLiveAssist.setRoleModel(context, r, e.uuid)
                            roleModels = MiniAppLiveAssist.roleModels(context)
                            pickRole = null
                        }) { Text(e.model.displayName.ifBlank { e.model.id }, fontSize = 12.sp) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickRole = null }) { Text(stringResource(R.string.miniapp_cancel)) }
            },
        )
    }
}
