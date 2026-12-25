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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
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
    return remember(sessionId) {
        androidx.compose.runtime.derivedStateOf {
            val n = state.value.count { it.parentSessionId == sessionId }
            TeamWorkspaceSummary(total = n, active = n)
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

    // Son görülen hâllerin kopyası: biten üye tracker'dan düşse de listede kalsın.
    val snapshots = remember(sessionId) { mutableStateMapOf<String, SubAgentActivityTracker.Member>() }
    val order = remember(sessionId) { mutableStateListOf<String>() }
    LaunchedEffect(live) {
        live.forEach { m ->
            if (!snapshots.containsKey(m.id)) {
                order.add(m.id)
                // [T-team-panel-memory] Uzun ekip oturumlarında anlık görüntü
                // haritası sınırsız büyümesin: en eski 40 üye dışındakiler
                // listeden düşer (etkin üyeler her zaman kalır).
                while (order.size > 40) {
                    val old = order.removeAt(0)
                    if (old !in liveIds) snapshots.remove(old)
                }
            }
            snapshots[m.id] = m
        }
    }

    var selectedId by remember(sessionId) { mutableStateOf<String?>(null) }
    var tab by remember(sessionId) { mutableStateOf(0) }
    val selected = selectedId?.let { snapshots[it] }
    val selectedActive = selectedId != null && selectedId in liveIds
    if (selectedId != null && selected == null) selectedId = null
    val orderedIds = order.filter { it in liveIds } + order.filter { it !in liveIds }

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
                }
                when (tab) {
                    0 -> MembersTab(
                        orderedIds = orderedIds,
                        liveIds = liveIds,
                        snapshots = snapshots,
                        onOpen = { selectedId = it },
                        onStop = onStop,
                    )
                    1 -> TasksTab(sessionId = sessionId, context = context)
                    else -> ActivityTab(sessionId = sessionId, snapshots = snapshots)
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
    LazyColumn(
        modifier = Modifier.fillMaxWidth().fillMaxHeight(),
        contentPadding = PaddingValues(vertical = 4.dp),
    ) {
        items(orderedIds, key = { it }) { id ->
            val m = snapshots[id] ?: return@items
            TeamMemberRow(
                member = m,
                isActive = id in liveIds,
                onOpen = { onOpen(id) },
                onStop = { onStop(id) },
            )
        }
    }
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
            member.error?.takeIf { it.isNotBlank() }?.let { err ->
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

/**
 * [T-team-activity] Canlı aktivite akışı: alt ajan olay yolu ([SubAgentEventBus])
 * üzerinden kim hangi görevde, ne zamandır çalışıyor, hangi araç hangi sonuçla
 * döndü. Olay yolu oturum başına son 300 olayı tutar; panel açılınca geçmişle
 * doldurulur, açıkken yeni olaylar akar.
 */
@Composable
private fun ActivityTab(
    sessionId: String,
    snapshots: Map<String, SubAgentActivityTracker.Member>,
) {
    var events by remember(sessionId) { mutableStateOf(SubAgentEventBus.recentFor(sessionId, 120)) }
    LaunchedEffect(sessionId) {
        runCatching {
            SubAgentEventBus.eventsFor(sessionId).collect { ev ->
                events = (events + ev).takeLast(120)
            }
        }
    }
    if (events.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.team_activity_empty),
                fontSize = 14.sp,
                color = ChatColors.secondaryText,
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().fillMaxHeight(),
        contentPadding = PaddingValues(vertical = 4.dp),
    ) {
        items(events.asReversed(), key = { it.runId + it.atMs + it::class.simpleName }) { ev ->
            ActivityRow(event = ev, member = snapshots[ev.runId])
        }
    }
}

@Composable
private fun ActivityRow(event: SubAgentEvent, member: SubAgentActivityTracker.Member?) {
    val role = member?.role?.takeIf { it.isNotBlank() }
    val actor = role ?: member?.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.team_activity_member)
    val time = remember(event.atMs) {
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(event.atMs))
    }
    val (text, tint) = when (event) {
        is SubAgentEvent.Spawned ->
            stringResource(R.string.team_activity_spawned, event.title) to ChatColors.primaryText
        is SubAgentEvent.TurnStarted ->
            stringResource(R.string.team_activity_turn, event.turn, event.cap) to ChatColors.secondaryText
        is SubAgentEvent.ToolInvoked ->
            stringResource(R.string.team_activity_tool_call, event.toolName) to IosBlue
        is SubAgentEvent.ToolFinished ->
            if (event.success) {
                stringResource(R.string.team_activity_tool_ok, event.toolName, event.durationMs) to ChatColors.primaryText
            } else {
                stringResource(R.string.team_activity_tool_failed, event.toolName, event.durationMs) to IosRed
            }
        is SubAgentEvent.RetryScheduled ->
            stringResource(R.string.team_activity_retry, event.attempt, event.maxAttempts, event.reason) to IosRed
        is SubAgentEvent.Completed ->
            if (event.success) {
                stringResource(R.string.team_activity_completed, event.turnsUsed, event.toolCalls) to ChatColors.primaryText
            } else {
                stringResource(R.string.team_activity_failed, event.turnsUsed, event.toolCalls) to IosRed
            }
        is SubAgentEvent.Stopped ->
            stringResource(R.string.team_activity_stopped) to ChatColors.secondaryText
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = actor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = ChatColors.primaryText,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(text = time, fontSize = 11.sp, color = ChatColors.secondaryText)
        }
        Text(
            text = text,
            fontSize = 12.sp,
            color = tint,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Üye satırında gösterilen "ne zamandır çalışıyor" sayacı (yalnız etkin üye için tikler). */
@Composable
private fun rememberElapsedSeconds(member: SubAgentActivityTracker.Member, isActive: Boolean): Long {
    var now by remember(member.id) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(member.id, isActive) {
        if (!isActive) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000L)
        }
    }
    val startedAt = member.steps.firstOrNull()?.startedAt ?: 0L
    if (startedAt <= 0L) return 0L
    return ((now - startedAt) / 1000L).coerceAtLeast(0L)
}

private fun formatElapsed(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%dh %02dm".format(h, m) else if (m > 0) "%dm %02ds".format(m, s) else "%ds".format(s)
}
