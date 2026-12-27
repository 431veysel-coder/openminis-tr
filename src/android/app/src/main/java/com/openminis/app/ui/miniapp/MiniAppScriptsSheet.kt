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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.openminis.app.R
import com.openminis.app.miniapp.MiniAppScripts
import com.openminis.app.miniapp.MiniAppBridge
import com.openminis.app.miniapp.MiniAppStorage
import com.openminis.app.service.SessionActivityTracker
import kotlinx.coroutines.launch

/**
 * [T-miniapp-scripts] Mini uygulama betik paneli.
 *
 * Görüntüleyicinin `</>` düğmesinden açılır: uygulamanın js/shell betiklerini
 * listeler (aç/kapat, çalıştır, sil), yeni betik ekler; ayrıca uygulama
 * depo klasörünün (assets/ data/) içeriğini gösterir. Betikler derlemeye
 * girmez — `scripts.json`'a yazılır ve uygulama açılışında/yüklemede çalışır.
 */
@Composable
internal fun MiniAppScriptsSheet(
    appId: String,
    appName: String,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var addMode by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("js") }
    var body by remember { mutableStateOf("") }
    var onOpen by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var lastOutput by remember { mutableStateOf<String?>(null) }
    // [T-miniapp-bridge] JS köprüsü anahtarı — window.minis API'sini açar/kapatır
    var bridgeOn by remember(appId) { mutableStateOf(MiniAppBridge.enabled(context, appId)) }

    val scripts = remember(appId, version) { MiniAppScripts.load(context, appId) }
    val files = remember(appId, version) { MiniAppStorage.list(context, appId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.miniapp_scripts_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.miniapp_scripts_hint, appName),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // [T-miniapp-bridge] window.minis köprüsü
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.miniapp_bridge_title),
                            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.miniapp_bridge_desc),
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = bridgeOn,
                        onCheckedChange = { on ->
                            bridgeOn = on
                            MiniAppBridge.setEnabled(context, appId, on)
                        },
                    )
                }

                if (files.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.miniapp_storage_files, files.size),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(files.take(12).joinToString("\n"), fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                if (scripts.isEmpty() && !addMode) {
                    Text(
                        text = stringResource(R.string.miniapp_scripts_empty),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                scripts.forEach { s ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${s.name.ifBlank { s.id }} [${s.kind}]" + if (s.onOpen) " · onOpen" else "",
                                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(s.body.take(48), fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (s.kind == "shell") {
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        val sid = SessionActivityTracker.activeSessions.value.firstOrNull()
                                            ?: SessionActivityTracker.presentSessions.value.firstOrNull()
                                        lastOutput = if (sid == null) context.getString(R.string.miniapp_scripts_no_session)
                                        else MiniAppScripts.runShell(context, sid, s.body).take(300)
                                        busy = false
                                    }
                                },
                            ) { Text(stringResource(R.string.miniapp_scripts_run), fontSize = 11.sp) }
                        }
                        Switch(
                            checked = s.enabled,
                            onCheckedChange = {
                                MiniAppScripts.setEnabled(context, appId, s.id, it)
                                version++; onChanged()
                            },
                        )
                        TextButton(onClick = {
                            MiniAppScripts.remove(context, appId, s.id)
                            version++; onChanged()
                        }) { Text(stringResource(R.string.miniapp_delete), fontSize = 11.sp) }
                    }
                }

                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.miniapp_scripts_running), fontSize = 11.sp,
                            modifier = Modifier.padding(start = 6.dp))
                    }
                }
                lastOutput?.let {
                    Text(stringResource(R.string.miniapp_scripts_output), fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(it.take(300), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface)
                }

                if (addMode) {
                    OutlinedTextField(
                        value = name, onValueChange = { name = it }, singleLine = true,
                        label = { Text(stringResource(R.string.miniapp_scripts_name), fontSize = 11.sp) },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (k in MiniAppScripts.Script.SCRIPT_KINDS) {
                            FilterChip(selected = kind == k, onClick = { kind = k },
                                label = { Text(k, fontSize = 11.sp) })
                        }
                        if (kind == "shell") {
                            FilterChip(selected = onOpen, onClick = { onOpen = !onOpen },
                                label = { Text("onOpen", fontSize = 11.sp) })
                        }
                    }
                    OutlinedTextField(
                        value = body, onValueChange = { body = it }, maxLines = 6,
                        label = { Text(stringResource(R.string.miniapp_scripts_body), fontSize = 11.sp) },
                    )
                    TextButton(
                        enabled = body.isNotBlank(),
                        onClick = {
                            MiniAppScripts.add(
                                context, appId,
                                MiniAppScripts.Script(id = "", name = name.trim(), kind = kind, body = body, onOpen = onOpen),
                            )
                            name = ""; body = ""; onOpen = false; addMode = false
                            version++; onChanged()
                        },
                    ) { Text(stringResource(R.string.miniapp_scripts_save)) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (addMode) addMode = false else addMode = true }) {
                Text(stringResource(if (addMode) R.string.miniapp_cancel else R.string.miniapp_scripts_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.miniapp_scripts_close)) }
        },
    )
}
