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
