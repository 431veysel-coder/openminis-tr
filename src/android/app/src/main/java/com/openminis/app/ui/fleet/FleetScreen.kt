package com.openminis.app.ui.fleet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.fleet.AgentFleetStore
import com.openminis.app.fleet.FleetAutoDriver
import com.openminis.app.ui.uipatch.UiPatchRow
import com.openminis.app.ui.uipatch.uiText
import com.openminis.app.fleet.AgentStatus
import com.openminis.app.fleet.FleetAgent
import com.openminis.app.fleet.FleetEvent
import com.openminis.app.fleet.FleetRunner
import com.openminis.app.fleet.FleetState
import com.openminis.app.fleet.FleetTask
import com.openminis.app.fleet.TaskStatus
import com.openminis.app.ui.settings.SettingsScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [T-agent-fleet] Ekip Çalışma Alanı ekranı.
 *
 * Ajanlar ve görev kuyruğu [AgentFleetStore] içinde kalıcıdır; bu ekran onu
 * okur/yazar ve [FleetRunner] ile sohbetten bağımsız headless oturumda
 * çalıştırır. Model ataması her ajan için ayrı yapılır (sohbet penceresindeki
 * model seçicinin ekip karşılığı).
 */
@Composable
fun FleetScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as? MinisApp
    val store = remember { FleetRunner.store(context) }
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf(FleetState()) }
    var events by remember { mutableStateOf<List<FleetEvent>>(emptyList()) }
    var showAdd by remember { mutableStateOf(false) }
    var modelFor by remember { mutableStateOf<FleetAgent?>(null) }
    var promptFor by remember { mutableStateOf<FleetAgent?>(null) }
    var taskFilterAgent by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(version) {
        val (s, e) = withContext(Dispatchers.IO) { store.load() to store.events(20) }
        state = s
        events = e
    }

    fun refresh() { version++ }

    fun runAgent(agentId: String) {
        busy = true
        scope.launch {
            FleetRunner.dispatchNext(context, agentId, waitForCompletion = false)
            busy = false
            refresh()
        }
    }

    fun tick() {
        scope.launch {
            FleetRunner.tickOnce(context)
            refresh()
        }
    }

    SettingsScaffold(
        title = uiText(R.string.fleet_title),
        onBack = onBack,
        actions = {
            TextButton(onClick = { showAdd = true }) { Text(stringResource(R.string.fleet_add_agent)) }
        },
    ) {
        UiPatchRow(screen = "team", sessionId = null)
        // Özet şeridi
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(
                    R.string.fleet_summary,
                    state.agents.size,
                    state.tasks.count { it.status == TaskStatus.QUEUED },
                    state.tasks.count { it.status == TaskStatus.RUNNING },
                ),
                style = MaterialTheme.typography.labelMedium,
            )
            TextButton(onClick = { tick() }) { Text(stringResource(R.string.fleet_tick)) }
        }

        if (state.agents.isEmpty()) {
            Text(
                stringResource(R.string.fleet_no_agents),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        }

        for (a in state.agents) {
            val entries = app?.providerRepository?.allVisibleEntries().orEmpty()
            val modelName = a.modelEntryId
                ?.let { id -> entries.firstOrNull { it.id == id }?.model?.displayName ?: id }
                ?: stringResource(R.string.fleet_default_model)
            val tasks = state.tasks.filter { it.agentId == a.id }
            Surface(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                tonalElevation = 2.dp,
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(a.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                statusLabel(a.status) + " · " + modelName,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        Row {
                            TextButton(
                                onClick = { promptFor = a },
                                enabled = !busy,
                            ) { Text(stringResource(R.string.fleet_task)) }
                            TextButton(
                                onClick = { runAgent(a.id) },
                                enabled = !busy,
                            ) { Text(stringResource(R.string.fleet_run)) }
                            TextButton(onClick = { modelFor = a }) {
                                Text(stringResource(R.string.fleet_model))
                            }
                        }
                    }
                    if (!a.lastError.isNullOrBlank()) {
                        Text(
                            stringResource(R.string.fleet_last_error, a.lastError.orEmpty()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { taskFilterAgent = if (taskFilterAgent == a.id) null else a.id }) {
                            Text(
                                stringResource(
                                    R.string.fleet_tasks_toggle,
                                    tasks.count { it.status == TaskStatus.QUEUED },
                                    tasks.count { it.status == TaskStatus.RUNNING },
                                    tasks.count { it.status == TaskStatus.DONE },
                                    tasks.count { it.status == TaskStatus.FAILED },
                                ),
                            )
                        }
                        TextButton(onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { store.removeAgent(a.id) }
                                refresh()
                            }
                        }) { Text(stringResource(R.string.fleet_delete)) }
                    }
                    if (taskFilterAgent == a.id) {
                        for (t in tasks.takeLast(10).reversed()) {
                            TaskRow(t, stringResource(R.string.fleet_resume), stringResource(R.string.fleet_cancel), onResume = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { store.resume(t.id) }
                                    refresh()
                                }
                            }, onCancel = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { store.cancel(t.id) }
                                    refresh()
                                }
                            })
                        }
                    }
                }
            }
        }

        // Son uyarılar
        Text(
            stringResource(R.string.fleet_events),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
        )
        if (events.isEmpty()) {
            Text(stringResource(R.string.fleet_events_empty), style = MaterialTheme.typography.bodySmall)
        }
        for (e in events) {
            Text(
                e.message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
    }

    // Yeni ajan
    if (showAdd) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text(stringResource(R.string.fleet_add_agent)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.fleet_agent_name)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val n = name.trim()
                    if (n.isNotEmpty()) {
                        scope.launch {
                            withContext(Dispatchers.IO) { store.addAgent(n) }
                            name = ""
                            showAdd = false
                            refresh()
                        }
                    }
                }) { Text(stringResource(R.string.fleet_add)) }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) { Text(stringResource(R.string.fleet_close)) }
            },
        )
    }

    // Görev verme
    promptFor?.let { agent ->
        var text by remember(agent.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { promptFor = null },
            title = { Text(stringResource(R.string.fleet_task_for, agent.name)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.fleet_prompt)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val p = text.trim()
                    if (p.isNotEmpty()) {
                        scope.launch {
                            withContext(Dispatchers.IO) { store.enqueue(agent.id, p) }
                            FleetRunnerAutoKick.kick(context)
                            promptFor = null
                            refresh()
                        }
                    }
                }) { Text(stringResource(R.string.fleet_queue)) }
            },
            dismissButton = {
                TextButton(onClick = { promptFor = null }) { Text(stringResource(R.string.fleet_close)) }
            },
        )
    }

    // Model seçici
    modelFor?.let { agent ->
        ModelPickDialog(
            entries = app?.providerRepository?.allVisibleEntries().orEmpty(),
            currentId = agent.modelEntryId,
            onPick = { id ->
                scope.launch {
                    withContext(Dispatchers.IO) { store.setModel(agent.id, id) }
                    modelFor = null
                    refresh()
                }
            },
            onDismiss = { modelFor = null },
        )
    }
}

@Composable
private fun TaskRow(
    t: FleetTask,
    resumeLabel: String,
    cancelLabel: String,
    onResume: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            t.status.name.lowercase() + " · " + t.prompt.replace("\n", " ").take(120),
            style = MaterialTheme.typography.bodySmall,
        )
        if (!t.resultSummary.isNullOrBlank()) {
            Text(t.resultSummary.orEmpty().take(160), style = MaterialTheme.typography.labelSmall)
        }
        if (!t.lastError.isNullOrBlank()) {
            Text(t.lastError.orEmpty().take(120), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onResume) { Text(resumeLabel) }
            TextButton(onClick = onCancel) { Text(cancelLabel) }
        }
    }
}

@Composable
private fun ModelPickDialog(
    entries: List<com.openminis.app.data.model.ModelEntry>,
    currentId: String?,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.fleet_model)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(onClick = { onPick(null) }) {
                    Text(stringResource(R.string.fleet_default_model) + if (currentId == null) " ✓" else "")
                }
                for (e in entries) {
                    TextButton(onClick = { onPick(e.id) }) {
                        Text(e.model.displayName + if (e.id == currentId) " ✓" else "")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.fleet_close)) }
        },
    )
}

@Composable
private fun statusLabel(status: AgentStatus): String =
    when (status) {
        AgentStatus.IDLE -> stringResource(R.string.fleet_status_idle)
        AgentStatus.QUEUED -> stringResource(R.string.fleet_status_queued)
        AgentStatus.RUNNING -> stringResource(R.string.fleet_status_running)
        AgentStatus.WAITING_INPUT -> stringResource(R.string.fleet_status_waiting)
        AgentStatus.PAUSED -> stringResource(R.string.fleet_status_paused)
        AgentStatus.ERROR -> stringResource(R.string.fleet_status_error)
        AgentStatus.COMPLETED -> stringResource(R.string.fleet_status_completed)
    }

/** [T-fleet-auto-driver] Ekip ekrani enqueue sonrasi surucuyu tetikler. */
private object FleetRunnerAutoKick {
    fun kick(context: android.content.Context) {
        runCatching { FleetAutoDriver.kick(context) }
    }
}
