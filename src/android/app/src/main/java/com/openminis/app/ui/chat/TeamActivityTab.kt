package com.openminis.app.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.R
import com.openminis.app.service.SubAgentActivityTracker
import com.openminis.app.service.SubAgentEvent
import com.openminis.app.service.SubAgentEventBus
import com.openminis.app.ui.theme.ChatColors
import com.openminis.app.ui.theme.IosBlue
import com.openminis.app.ui.theme.IosRed

/**
 * [T-team-activity-keys] LazyColumn öğe anahtarı. Liste konumu (`idx`) dahil
 * edilir: aynı milisaniyede gelen iki olay (ör. iki sub-agent Spawned) yalnız
 * runId+atMs ile çakışıyor ve release derlemede duplicate-key çökmesi
 * üretiyordu ("Key ... was already used").
 */
internal fun teamActivityItemKey(idx: Int, runId: String, atMs: Long): String = "$runId:$atMs:$idx"

/**
 * [T-team-activity] Canlı aktivite akışı: alt ajan olay yolu ([SubAgentEventBus])
 * üzerinden kim hangi görevde, ne zamandır çalışıyor, hangi araç hangi sonuçla
 * döndü. Olay yolu oturum başına son 300 olayı tutar; panel açılınca geçmişle
 * doldurulur, açıkken yeni olaylar akar.
 */
@Composable
internal fun ActivityTab(
    sessionId: String,
    snapshots: Map<String, SubAgentActivityTracker.Member>,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var events by remember(sessionId) { mutableStateOf(SubAgentEventBus.recentFor(sessionId, 120)) }
    // [T-team-journal-mirror] CLI ekip günlüğü (handoff, oy, durum değişimi) oturum
    // çalışma alanındaki `.team/journal.jsonl` aynasından okunur; 4 sn'de bir tazelenir.
    var journal by remember(sessionId) { mutableStateOf(readTeamJournal(context, sessionId)) }
    LaunchedEffect(sessionId) {
        runCatching {
            SubAgentEventBus.eventsFor(sessionId).collect { ev ->
                events = (events + ev).takeLast(120)
            }
        }
    }
    LaunchedEffect(sessionId) {
        while (true) {
            journal = readTeamJournal(context, sessionId)
            kotlinx.coroutines.delay(4_000L)
        }
    }
    if (events.isEmpty() && journal.isEmpty()) {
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
        // [T-team-activity-keys] Anahtarın liste konumunu da içermesi ZORUNLU:
        // aynı milisaniyede gelen iki olay (ör. iki sub-agent Spawned) aynı
        // runId+atMs+sınıf adına sahip olur; obfuscated release'te sınıf adı
        // "o0" gibi kısalır ve LazyColumn duplicate-key ile çöker.
        itemsIndexed(journal.asReversed(), key = { idx, it -> "j-" + idx + "-" + it.seq + "-" + it.ts }) { _, row ->
            JournalRow(row)
        }
        itemsIndexed(events.asReversed(), key = { idx, ev -> teamActivityItemKey(idx, ev.runId, ev.atMs) }) { _, ev ->
            ActivityRow(event = ev, member = snapshots[ev.runId])
        }
    }
}

internal data class TeamJournalRow(
    val seq: Int,
    val ts: Long,
    val type: String,
    val actor: String,
    val text: String,
    val from: String,
    val to: String,
    val tool: String,
    val status: String,
)

/** `.team/journal.jsonl` (minis-team/minis-collab olay aynası) → son 60 satır. */
internal fun readTeamJournal(context: android.content.Context, sessionId: String): List<TeamJournalRow> {
    return runCatching {
        val dir = com.openminis.app.sandbox.SessionWorkspace.hostDir(context.filesDir, sessionId, "workspace")
        val f = java.io.File(dir, ".team/journal.jsonl")
        if (!f.isFile) return@runCatching emptyList<TeamJournalRow>()
        f.readLines(Charsets.UTF_8).takeLast(60).mapNotNull { line ->
            runCatching {
                val o = org.json.JSONObject(line)
                TeamJournalRow(
                    seq = o.optInt("seq"),
                    ts = o.optLong("ts"),
                    type = o.optString("type"),
                    actor = o.optString("actor"),
                    text = o.optString("note").ifBlank { o.optString("text") },
                    from = o.optString("from"),
                    to = o.optString("to"),
                    tool = o.optString("tool"),
                    status = o.optString("status"),
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())
}

@Composable
private fun JournalRow(row: TeamJournalRow) {
    val time = remember(row.ts) {
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(row.ts))
    }
    val head = when (row.type) {
        "handoff" -> row.actor + " → " + row.to
        "vote" -> row.actor
        else -> row.actor
    }
    val body = buildList {
        if (row.type.isNotBlank()) add("[" + row.type + "]")
        if (row.tool.isNotBlank()) add(row.tool)
        if (row.status.isNotBlank()) add(row.status)
        if (row.text.isNotBlank()) add(row.text)
    }.joinToString(" ")
    val tint = when {
        row.status == "error" || row.status == "rejected" -> IosRed
        row.type == "handoff" -> IosBlue
        else -> ChatColors.secondaryText
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = head,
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
            text = body,
            fontSize = 12.sp,
            color = tint,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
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
internal fun rememberElapsedSeconds(member: SubAgentActivityTracker.Member, isActive: Boolean): Long {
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

internal fun formatElapsed(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%dh %02dm".format(h, m) else if (m > 0) "%dm %02ds".format(m, s) else "%ds".format(s)
}
