package com.openminis.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import com.openminis.app.service.SubAgentPhase
import com.openminis.app.ui.theme.ChatColors
import com.openminis.app.ui.theme.IosRed
import com.openminis.app.ui.theme.m3Icon

/**
 * [T-team-workspace-panel] Sohbet ekranının sağ tarafındaki "Ekip Çalışma
 * Alanı" paneli.
 *
 * - Bu oturumda çalışan/çalışmış alt ajan üyelerini görevleriyle listeler.
 * - Bir üyeye dokununca sohbeti (adım dökümü) açılır; kullanıcı yönlendirme
 *   (steer) mesajı göndererek sohbete katılabilir.
 * - Tracker biten üyeyi aktif listeden çıkarır; panel son hâlini sakladığı
 *   için bitmiş görevlerin sohbeti de okunabilir kalır.
 */
@Composable
internal fun TeamWorkspacePanel(
    sessionId: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val allMembers by SubAgentActivityTracker.members.collectAsStateWithLifecycle()
    val live = remember(allMembers, sessionId) {
        allMembers.filter { it.parentSessionId == sessionId }
    }
    val liveIds = remember(live) { live.map { it.id }.toSet() }

    // Son görülen hâllerin kopyası: biten üye tracker'dan düşse de panelde kalsın.
    val snapshots = remember(sessionId) { mutableStateMapOf<String, SubAgentActivityTracker.Member>() }
    val order = remember(sessionId) { mutableStateListOf<String>() }
    LaunchedEffect(live) {
        live.forEach { m ->
            if (!snapshots.containsKey(m.id)) order.add(m.id)
            snapshots[m.id] = m
        }
    }

    var selectedId by remember(sessionId) { mutableStateOf<String?>(null) }
    val orderedIds = order.filter { it in liveIds } + order.filter { it !in liveIds }
    val selected = selectedId?.let { snapshots[it] }
    val selectedActive = selectedId != null && selectedId in liveIds
    if (selectedId != null && selected == null) selectedId = null

    Surface(
        color = ChatColors.background,
        modifier = modifier.fillMaxHeight(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected != null) {
                    IconButton(onClick = { selectedId = null }) {
                        Icon(
                            m3Icon(Icons.AutoMirrored.Filled.ArrowBack),
                            contentDescription = stringResource(R.string.team_panel_back),
                            tint = ChatColors.primaryText,
                        )
                    }
                } else {
                    Icon(
                        m3Icon(Icons.Outlined.Groups),
                        contentDescription = null,
                        tint = ChatColors.secondaryText,
                        modifier = Modifier.padding(start = 4.dp).size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (selected != null) {
                            memberLabel(selected)
                        } else {
                            stringResource(R.string.team_panel_title)
                        },
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ChatColors.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (selected == null) {
                        Text(
                            text = stringResource(
                                R.string.team_panel_member_count,
                                orderedIds.size,
                                liveIds.size,
                            ),
                            fontSize = 12.sp,
                            color = ChatColors.secondaryText,
                            maxLines = 1,
                        )
                    }
                }
                IconButton(onClick = onClose) {
                    Icon(
                        m3Icon(Icons.Default.Close),
                        contentDescription = stringResource(R.string.team_panel_close),
                        tint = ChatColors.secondaryText,
                    )
                }
            }
            HorizontalDivider(color = ChatColors.separator)
            if (selected != null) {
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
                    onStop = { SubAgentActivityTracker.stop(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
            } else if (orderedIds.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 20.dp),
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
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    items(orderedIds, key = { it }) { id ->
                        val m = snapshots[id] ?: return@items
                        TeamMemberRow(
                            member = m,
                            isActive = id in liveIds,
                            onOpen = { selectedId = id },
                            onStop = { SubAgentActivityTracker.stop(id) },
                        )
                    }
                }
            }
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
            .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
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
                    stringResource(
                        R.string.subagent_turn_of,
                        member.turnIndex.coerceAtLeast(1),
                        member.turnCap,
                    )
                } else {
                    null
                },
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
            IconButton(onClick = onStop) {
                Icon(
                    m3Icon(Icons.Filled.Stop),
                    contentDescription = stringResource(R.string.subagent_stop_desc, member.title),
                    tint = IosRed,
                )
            }
        } else {
            Spacer(Modifier.width(40.dp))
        }
    }
}
