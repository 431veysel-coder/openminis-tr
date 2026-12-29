package com.openminis.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.PlayCircleFilled
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.R
import com.openminis.app.service.SubAgentActivityTracker
import com.openminis.app.service.SubAgentEvent
import com.openminis.app.service.SubAgentEventBus
import com.openminis.app.service.SubAgentPhase
import com.openminis.app.service.TeamRosterStore
import com.openminis.app.tools.AgentPlanStore
import com.openminis.app.ui.theme.ChatColors
import com.openminis.app.ui.theme.IosBlue
import com.openminis.app.ui.theme.IosRed
import com.openminis.app.ui.theme.m3Icon

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.R
import com.openminis.app.fleet.AgentStatus
import com.openminis.app.fleet.FleetRunner
import com.openminis.app.fleet.FleetState
import com.openminis.app.fleet.TaskStatus
import com.openminis.app.service.SubAgentActivityTracker
import com.openminis.app.ui.theme.ChatColors
import com.openminis.app.ui.theme.IosRed
import kotlinx.coroutines.launch

/** [T-team-workspace] Canlı/arşiv üye → saf satır modeli (TeamWorkspaceState). */
internal fun SubAgentActivityTracker.Member.toAgentRow(isLive: Boolean): TeamAgentRow {
    val status = when {
        error != null -> "error"
        isLive -> "working"
        else -> "idle"
    }
    return TeamAgentRow(
        id = id,
        name = title.ifBlank { role ?: id.take(8) },
        model = model.orEmpty(),
        status = status,
        lastError = error.orEmpty(),
        queuedTasks = 0,
        runningTasks = if (isLive) 1 else 0,
        lastActiveAtMs = startedAt,
    )
}

/**
 * [T-team-workspace-agents] "Ajanlar" sekmesi — fleet deposunu doğrudan tüketir
 * (ayrı kopya state yok). Ekle/sil/model/tick tam FleetScreen'dedir; burada
 * özet + ajan satırları + tick kısayolu görünür.
 */
@Composable
internal fun AgentsTab(context: android.content.Context) {
    val store = remember { FleetRunner.store(context) }
    val scope = rememberCoroutineScope()
    var version by remember { mutableStateOf(0) }
    var state by remember { mutableStateOf(FleetState()) }
    LaunchedEffect(version) {
        state = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { store.load() }.getOrDefault(FleetState())
        }
    }
    val rows = remember(state) {
        state.agents.map { a ->
            TeamAgentRow(
                id = a.id,
                name = a.name,
                model = a.modelEntryId.orEmpty(),
                status = when (a.status) {
                    AgentStatus.RUNNING -> "working"
                    AgentStatus.ERROR -> "error"
                    AgentStatus.PAUSED -> "paused"
                    AgentStatus.QUEUED -> "queued"
                    else -> "idle"
                },
                lastError = a.lastError.orEmpty(),
                queuedTasks = state.tasks.count { it.agentId == a.id && it.status == TaskStatus.QUEUED },
                runningTasks = state.tasks.count { it.agentId == a.id && it.status == TaskStatus.RUNNING },
                lastActiveAtMs = a.updatedAtMs,
            )
        }
    }
    val summary = remember(rows) { summarizeTeam(rows) }
    Column(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.team_agents_summary, summary.total, summary.queued),
                fontSize = 12.sp,
                color = ChatColors.secondaryText,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = {
                scope.launch {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { FleetRunner.tickOnce(context) }
                    }
                    version++
                }
            }) { Text(stringResource(R.string.team_agents_tick)) }
        }
        if (rows.isEmpty()) {
            Text(
                text = stringResource(R.string.team_agents_empty),
                fontSize = 13.sp,
                color = ChatColors.secondaryText,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
            return@Column
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            items(sortTeamAgents(rows), key = { it.id }) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(row.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = ChatColors.primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val modelLine = if (row.model.isBlank()) row.badge().label else "${row.model} · ${row.badge().label}"
                        Text(modelLine, fontSize = 12.sp, color = ChatColors.secondaryText, maxLines = 1)
                        if (row.lastError.isNotBlank()) {
                            Text(row.lastError, fontSize = 11.sp, color = IosRed, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (row.queuedTasks > 0 || row.runningTasks > 0) {
                        Text(
                            text = stringResource(R.string.team_agents_queue, row.queuedTasks, row.runningTasks),
                            fontSize = 12.sp,
                            color = ChatColors.secondaryText,
                        )
                    }
                }
            }
        }
    }
}

/**
 * [T-team-workspace-screen] Ekip Çalışma Alanı'nın tam ekran hâli (`Routes.FLEET`).
 * Sheet ile aynı gövdeyi (TeamWorkspaceSheet) barındırır — tek kaynak, iki sunum.
 */
@Composable
internal fun TeamWorkspaceScreen(sessionId: String, onBack: () -> Unit) {
    TeamWorkspaceSheet(sessionId = sessionId, onDismiss = onBack)
}

@Composable
private fun TasksTab(sessionId: String, context: android.content.Context) {
    val version by AgentPlanStore.version.collectAsStateWithLifecycle()
    var plans by remember(sessionId) { mutableStateOf<List<AgentPlanStore.Plan>>(emptyList()) }
    LaunchedEffect(version, sessionId) {
        plans = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { AgentPlanStore.list(sessionId, context) }.getOrDefault(emptyList())
        }
    }
    if (plans.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.team_tasks_empty),
                fontSize = 14.sp,
                color = ChatColors.secondaryText,
            )
        }
        return
    }
    // [T-team-kanban] Four lanes: todo → doing → waiting for review → done.
    // A failed item sits in the review lane because it needs a human/agent
    // look before it can be closed. The board scrolls horizontally so each
    // lane keeps a readable width on a phone screen.
    val lanes = listOf(
        KanbanLane(stringResource(R.string.team_kanban_todo), plans.filter { it.status == "pending" }, ChatColors.secondaryText),
        KanbanLane(stringResource(R.string.team_kanban_doing), plans.filter { it.status == "active" }, IosBlue),
        KanbanLane(stringResource(R.string.team_kanban_review), plans.filter { it.status == "review" || it.status == "failed" }, IosRed),
        KanbanLane(stringResource(R.string.team_kanban_done), plans.filter { it.status == "done" }, ChatColors.primaryText.copy(alpha = 0.6f)),
    )
    KanbanBoard(lanes)
}

private data class KanbanLane(
    val title: String,
    val items: List<AgentPlanStore.Plan>,
    val tint: Color,
)

@Composable
private fun KanbanBoard(lanes: List<KanbanLane>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        lanes.forEach { lane ->
            Column(
                modifier = Modifier
                    .width(232.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ChatColors.secondaryBg)
                    .padding(vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = lane.title,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = lane.tint,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = lane.items.size.toString(),
                        fontSize = 11.sp,
                        color = ChatColors.secondaryText,
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (lane.items.isEmpty()) {
                        Text(
                            text = stringResource(R.string.team_kanban_empty),
                            fontSize = 12.sp,
                            color = ChatColors.secondaryText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                    lane.items.forEach { plan -> TaskRow(plan) }
                }
            }
        }
    }
}

@Composable
private fun TaskRow(plan: AgentPlanStore.Plan) {
    val icon = when (plan.status) {
        "done" -> Icons.Filled.CheckCircle
        "active" -> Icons.Filled.PlayCircle
        "review" -> Icons.Filled.PlayCircle
        "failed" -> Icons.Filled.Error
        else -> Icons.Outlined.RadioButtonUnchecked
    }
    val tint = when (plan.status) {
        "done" -> ChatColors.primaryText.copy(alpha = 0.6f)
        "active" -> IosBlue
        "review" -> ChatColors.secondaryText
        "failed" -> IosRed
        else -> ChatColors.secondaryText
    }
    val label = when (plan.status) {
        "done" -> stringResource(R.string.subagent_status_done)
        "active" -> stringResource(R.string.subagent_status_running)
        "review" -> stringResource(R.string.team_task_review)
        "failed" -> stringResource(R.string.subagent_status_failed)
        else -> stringResource(R.string.team_task_pending)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(m3Icon(icon), contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = plan.title,
                fontSize = 14.sp,
                color = ChatColors.primaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (plan.description.isNotBlank()) {
                Text(
                    text = plan.description,
                    fontSize = 12.sp,
                    color = ChatColors.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = label,
                fontSize = 11.sp,
                color = tint,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TeamMemberRow(
    member: SubAgentActivityTracker.Member,
    isActive: Boolean,
    onOpen: () -> Unit,
    onStop: () -> Unit,
) {
    val phase = SubAgentPhase.fromKey(member.phase)
    val elapsedSeconds = rememberElapsedSeconds(member, isActive)
    val dotColor: Color = when {
        isActive -> phaseColor(phase)
        member.error != null -> IosRed
        else -> ChatColors.disabledText
    }
    val statusLine = when {
        isActive -> {
            val phaseLabel = stringResource(phase.labelRes())
            if (member.currentTool.isNotBlank()) phaseLabel + " · " + member.currentTool else phaseLabel
        }
        member.error == "stopped" -> stringResource(R.string.team_status_stopped)
        member.error != null -> stringResource(R.string.subagent_status_failed)
        else -> stringResource(R.string.subagent_status_done)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 5.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = member.title.ifBlank { stringResource(R.string.subagent_fallback_label) },
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = ChatColors.primaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val identity = listOfNotNull(
                member.role?.takeIf { it.isNotBlank() },
                member.model?.takeIf { it.isNotBlank() },
                if (member.turnCap > 0) {
                    stringResource(R.string.subagent_turn_of, member.turnIndex.coerceAtLeast(1), member.turnCap)
                } else null,
                if (isActive && elapsedSeconds > 0L) {
                    stringResource(R.string.team_member_elapsed, formatElapsed(elapsedSeconds))
                } else null,
            ).joinToString(" · ")
            if (identity.isNotBlank()) {
                Text(
                    text = identity,
                    fontSize = 12.sp,
                    color = ChatColors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = statusLine,
                fontSize = 12.sp,
                color = if (isActive) dotColor else ChatColors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            member.lastStep.takeIf { it.isNotBlank() }?.let { last ->
                Text(
                    text = stringResource(R.string.team_member_last_output, last),
                    fontSize = 11.sp,
                    color = ChatColors.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            member.error?.takeIf { it.isNotBlank() && it != "stopped" }?.let { err ->
                Text(
                    text = err,
                    fontSize = 11.sp,
                    color = IosRed,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isActive) {
            IconButton(onClick = onStop, modifier = Modifier.size(48.dp)) {
                Icon(
                    m3Icon(Icons.Filled.Stop),
                    contentDescription = stringResource(R.string.subagent_stop_desc, member.title),
                    tint = IosRed,
                )
            }
        }
    }
}

/**
 * Sohbet ekranının sağ kenarındaki katlanmış "Ekip" sekmesi: ikon + üye sayısı.
 * Dokununca [TeamWorkspaceSheet] açılır. Küçük ekranlarda sohbetin genişliğini
 * yemez; yalnızca dar bir şerit kaplar.
 */
@Composable
internal fun TeamEdgeTab(
    memberCount: Int,
    activeCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = ChatColors.secondaryBg,
        shape = RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp),
        shadowElevation = 2.dp,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                m3Icon(Icons.Filled.Groups),
                contentDescription = stringResource(R.string.team_panel_title),
                tint = if (activeCount > 0) MaterialTheme.colorScheme.primary else ChatColors.secondaryText,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = if (activeCount > 0) "$activeCount" else "$memberCount",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = ChatColors.primaryText,
            )
            Text(
                text = stringResource(R.string.team_edge_tab),
                fontSize = 9.sp,
                color = ChatColors.secondaryText,
                maxLines = 1,
            )
        }
    }
}
