package com.openminis.app.ui.sandbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import com.openminis.app.R
import com.openminis.app.sandbox.TerminalLanes
import com.openminis.app.ui.settings.SettingsScaffold

/**
 * [T-tmux-lanes-screen] tmux benzeri terminal lane'lerinin ekran yüzeyi.
 *
 * Önceden lane'ler yalnız `tmux` aracıyla görünüyordu; kullanıcı çekmeceden
 * erişemiyordu. Bu ekran aynı [TerminalLanes] defterini okur: lane oluştur,
 * komut çalıştır (arka planda), çıktıyı izle, kes, kapat.
 */
@Composable
internal fun TerminalLanesScreen(
    sessionId: String?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var command by remember { mutableStateOf("") }
    var targetLane by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { TerminalLanes.attach(context) }
    val all by TerminalLanes.lanes.collectAsStateWithLifecycle()
    val lanes = remember(all, sessionId) {
        if (sessionId.isNullOrBlank()) all else all.filter { it.ownerSessionId == sessionId }
    }
    val owner = sessionId?.takeIf { it.isNotBlank() } ?: "ui"
    val selected = lanes.firstOrNull { it.id == targetLane } ?: lanes.firstOrNull()

    SettingsScaffold(
        title = stringResource(R.string.terminal_lanes_title),
        onBack = onBack,
        actions = {
            IconButton(onClick = {
                val lane = TerminalLanes.create(owner, "")
                if (lane != null) targetLane = lane.id
            }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.terminal_lanes_new))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.terminal_lanes_subtitle),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (lanes.isEmpty()) {
                Text(
                    text = stringResource(R.string.terminal_lanes_empty),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            lanes.forEach { lane ->
                val isSel = selected?.id == lane.id
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 4.dp),
                    ) {
                        Text(
                            text = "${lane.id} · ${lane.label}" +
                                if (lane.running) " · RUNNING" else "",
                            fontSize = 13.sp,
                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = lane.runs.lastOrNull()?.let { r ->
                                (r.exitCode?.let { "çıkış=$it " } ?: "") + r.command.take(70)
                            } ?: stringResource(R.string.terminal_lanes_idle),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = { targetLane = lane.id }) {
                        Text(if (isSel) stringResource(R.string.terminal_lanes_selected)
                            else stringResource(R.string.terminal_lanes_select), fontSize = 11.sp)
                    }
                    if (lane.running) {
                        OutlinedButton(onClick = { TerminalLanes.interrupt(lane.ownerSessionId, lane.id) }) {
                            Text(stringResource(R.string.terminal_lanes_stop), fontSize = 11.sp)
                        }
                    } else {
                        OutlinedButton(onClick = { TerminalLanes.close(lane.ownerSessionId, lane.id) }) {
                            Text(stringResource(R.string.terminal_lanes_close), fontSize = 11.sp)
                        }
                    }
                }
                HorizontalDivider()
            }

            if (selected != null) {
                Text(
                    text = stringResource(R.string.terminal_lanes_command_for, selected.id),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = command,
                    onValueChange = { command = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.terminal_lanes_command_hint), fontSize = 12.sp) },
                    singleLine = true,
                )
                Button(
                    onClick = {
                        val cmd = command.trim()
                        if (cmd.isNotEmpty()) {
                            TerminalLanes.runDetached(context, selected.ownerSessionId, selected.id, cmd)
                            command = ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.terminal_lanes_run), fontSize = 13.sp)
                }

                val last = selected.runs.lastOrNull()
                Text(
                    text = last?.outputTail?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.terminal_lanes_output_empty),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
