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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.openminis.app.ui.uipatch.UiPatchRow
import com.openminis.app.fleet.AgentStatus
import com.openminis.app.fleet.FleetRunner
import com.openminis.app.fleet.FleetState
import com.openminis.app.fleet.TaskStatus
import kotlinx.coroutines.launch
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

/** Kenar sekmesi için türetilmiş, yapısal olarak kararlı özet ([T-team-panel-recomp]). */
internal data class TeamWorkspaceSummary(val total: Int, val active: Int)

/**
 * [T-team-panel-recomp] Oturumun ekip özeti TÜRETİLMİŞ durumda: tracker her
 * akış parçasında yeni liste yayınlar; doğrudan okunsaydı bütün ChatScreen her
 * token'da yeniden bileşenlenirdi. [derivedStateOf] yalnızca sayılar değişince
 * çağıranı geçersiz kılar.
 */
@Composable
internal fun rememberTeamWorkspaceSummary(sessionId: String): TeamWorkspaceSummary {
    val state = SubAgentActivityTracker.members.collectAsStateWithLifecycle()
    // [T-team-roster] Özet canlı üyeleri + kalıcı listedeki geçmiş üyeleri sayar:
    // iş bitince tracker boşalır ama "Ekip" sekmesi kaybolmamalı.
    LaunchedEffect(sessionId) { TeamRosterStore.ensureLoaded(sessionId) }
    val rosterMap by TeamRosterStore.bySession.collectAsStateWithLifecycle()
    return remember(sessionId) {
        androidx.compose.runtime.derivedStateOf {
            val liveIds = state.value.filter { it.parentSessionId == sessionId }.map { it.id }.toSet()
            val archivedIds = rosterMap[sessionId].orEmpty().map { it.id }
            TeamWorkspaceSummary(
                total = (liveIds + archivedIds).toSet().size,
                active = liveIds.size,
            )
        }
    }.value
}

/**
 * [T-team-workspace-panel] Android'e uyarlanmış Ekip Çalışma Alanı.
 *
 * Masaüstü tarzı sabit sağ sütun yerine:
 *  - sohbet ekranının sağ kenarında küçültülmüş bir "Ekip" sekmesi (katlanmış,
 *    yalnızca ikon + üye sayısı) durur; dokununca açılır,
 *  - açılan görünüm bir alt sayfadır (ModalBottomSheet) ve iki sekme içerir:
 *      · Üyeler: çalışan/çalışmış alt ajanlar; bir üyeye dokununca sohbeti
 *        (adım dökümü + yönlendirme kutusu) açılır,
 *      · Görevler: bu oturumun plan panosu adımları ve durumları.
 * Dokunma hedefleri 48dp, satırlar tek elle kullanılabilir.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TeamWorkspaceSheet(
    sessionId: String,
    onDismiss: () -> Unit,
    onStop: (String) -> Unit = { SubAgentActivityTracker.stop(it) },
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val allMembers by SubAgentActivityTracker.members.collectAsStateWithLifecycle()
    val live = remember(allMembers, sessionId) {
        allMembers.filter { it.parentSessionId == sessionId }
    }
    val liveIds = remember(live) { live.map { it.id }.toSet() }

    // [T-team-roster] Kalıcı ekip listesi + canlı üyeler birleşik anlık görüntüsü:
    // biten üye tracker'dan düşer ama kayıttan geri gelir, sohbeti salt okunur açılır.
    LaunchedEffect(sessionId) { TeamRosterStore.ensureLoaded(sessionId) }
    val rosterMap by TeamRosterStore.bySession.collectAsStateWithLifecycle()
    val archived = rosterMap[sessionId].orEmpty()
    val snapshots: Map<String, SubAgentActivityTracker.Member> = remember(live, archived) {
        val out = LinkedHashMap<String, SubAgentActivityTracker.Member>()
        archived.forEach { out[it.id] = it.toMember() }
        live.forEach { out[it.id] = it } // canlı hâl geçmişin üstünde
        out
    }

    var selectedId by remember(sessionId) { mutableStateOf<String?>(null) }
    var tab by remember(sessionId) { mutableStateOf(0) }
    val selected = selectedId?.let { snapshots[it] }
    val selectedActive = selectedId != null && selectedId in liveIds
    if (selectedId != null && selected == null) selectedId = null
    // [T-team-workspace] Saf durum modülü (TeamWorkspaceState) panelin sıralamasını,
    // rozetini ve sayaçlarını besler: canlı/arşiv üye → TeamAgentRow → sortTeamAgents.
    val agentRows = remember(snapshots, liveIds) {
        snapshots.values.map { it.toAgentRow(isLive = it.id in liveIds) }
    }
    val orderedIds = remember(agentRows) { sortTeamAgents(agentRows).map { it.id } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = ChatColors.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected != null) {
                    IconButton(onClick = { selectedId = null }, modifier = Modifier.size(48.dp)) {
                        Icon(
                            m3Icon(Icons.AutoMirrored.Filled.ArrowBack),
                            contentDescription = stringResource(R.string.team_panel_back),
                            tint = ChatColors.primaryText,
                        )
                    }
                } else {
                    Icon(
                        m3Icon(Icons.Filled.Groups),
                        contentDescription = null,
                        tint = ChatColors.secondaryText,
                        modifier = Modifier.padding(start = 4.dp).size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (selected != null) memberLabel(selected) else stringResource(R.string.team_panel_title),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ChatColors.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (selected == null) {
                        Text(
                            text = stringResource(R.string.team_panel_member_count, orderedIds.size, liveIds.size),
                            fontSize = 12.sp,
                            color = ChatColors.secondaryText,
                            maxLines = 1,
                        )
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(
                        m3Icon(Icons.Default.Close),
                        contentDescription = stringResource(R.string.team_panel_close),
                        tint = ChatColors.secondaryText,
                    )
                }
            }
            if (selected != null) {
                HorizontalDivider(color = ChatColors.separator)
                if (!selectedActive) {
                    Text(
                        text = stringResource(R.string.team_panel_readonly_hint),
                        fontSize = 12.sp,
                        color = ChatColors.secondaryText,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
                SubAgentConversationContent(
                    member = selected,
                    isActive = selectedActive,
                    onStop = onStop,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            } else {
                TabRow(
                    selectedTabIndex = tab,
                    containerColor = ChatColors.background,
                    contentColor = MaterialTheme.colorScheme.primary,
                ) {
                    Tab(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        text = { Text(stringResource(R.string.team_tab_members)) },
                        icon = { Icon(m3Icon(Icons.Filled.Groups), contentDescription = null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.height(48.dp),
                    )
                    Tab(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        text = { Text(stringResource(R.string.team_tab_tasks)) },
                        icon = { Icon(m3Icon(Icons.Filled.CheckCircle), contentDescription = null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.height(48.dp),
                    )
                    Tab(
                        selected = tab == 2,
                        onClick = { tab = 2 },
                        text = { Text(stringResource(R.string.team_tab_activity)) },
                        icon = { Icon(m3Icon(Icons.Filled.PlayCircleFilled), contentDescription = null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.height(48.dp),
                    )
                    Tab(
                        selected = tab == 3,
                        onClick = { tab = 3 },
                        text = { Text(stringResource(R.string.team_tab_agents)) },
                        icon = { Icon(m3Icon(Icons.Filled.PlayCircle), contentDescription = null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.height(48.dp),
                    )
                }
                UiPatchRow(screen = "team", sessionId = sessionId)
                when (tab) {
                    0 -> MembersTab(
                        orderedIds = orderedIds,
                        liveIds = liveIds,
                        snapshots = snapshots,
                        onOpen = { selectedId = it },
                        onStop = onStop,
                    )
                    1 -> TasksTab(sessionId = sessionId, context = context)
                    2 -> ActivityTab(sessionId = sessionId, snapshots = snapshots)
                    else -> AgentsTab(context = context)
                }
            }
        }
    }
}

@Composable
private fun MembersTab(
    orderedIds: List<String>,
    liveIds: Set<String>,
    snapshots: Map<String, SubAgentActivityTracker.Member>,
    onOpen: (String) -> Unit,
    onStop: (String) -> Unit,
) {
    if (orderedIds.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.team_panel_empty_title),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = ChatColors.primaryText,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.team_panel_empty_body),
                fontSize = 13.sp,
                color = ChatColors.secondaryText,
            )
        }
        return
    }
    val rows = remember(orderedIds, snapshots, liveIds) {
        orderedIds.mapNotNull { id -> snapshots[id]?.let { it.toAgentRow(isLive = id in liveIds) } }
    }
    var query by remember { mutableStateOf("") }
    var badgeFilter by remember { mutableStateOf<TeamBadge?>(null) }
    val filtered = remember(rows, query, badgeFilter) { filterTeamAgents(rows, query, badgeFilter) }
    val summary = remember(rows) { summarizeTeam(rows) }
    Column(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
        Text(
            text = stringResource(R.string.team_summary_counts, summary.working, summary.queued, summary.errors),
            fontSize = 12.sp,
            color = ChatColors.secondaryText,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            singleLine = true,
            label = { Text(stringResource(R.string.team_search_hint)) },
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                selected = badgeFilter == null,
                onClick = { badgeFilter = null },
                label = { Text(stringResource(R.string.team_filter_all)) },
            )
            listOf(TeamBadge.WORKING, TeamBadge.QUEUED, TeamBadge.ERROR, TeamBadge.PAUSED).forEach { b ->
                FilterChip(
                    selected = badgeFilter == b,
                    onClick = { badgeFilter = if (badgeFilter == b) null else b },
                    label = { Text(b.label) },
                )
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            items(filtered, key = { it.id }) { row ->
                val m = snapshots[row.id] ?: return@items
                TeamMemberRow(
                    member = m,
                    isActive = row.id in liveIds,
                    onOpen = { onOpen(row.id) },
                    onStop = { onStop(row.id) },
                )
            }
        }
    }
}

/** [T-team-workspace] Canlı/arşiv üye → saf satır modeli (TeamWorkspaceState). */
private fun SubAgentActivityTracker.Member.toAgentRow(isLive: Boolean): TeamAgentRow {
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
private fun AgentsTab(context: android.content.Context) {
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
