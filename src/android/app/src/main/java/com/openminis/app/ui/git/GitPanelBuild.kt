package com.openminis.app.ui.git

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.R
import com.openminis.app.ciseat.BuildSeat
import com.openminis.app.ciseat.BuildSeatStore
import com.openminis.app.ciseat.CiActionsClient
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.ui.theme.m3Icon

private val BuildOkGreen = Color(0xFF34C759)
private val BuildRunBlue = Color(0xFF007AFF)
private val BuildWarnAmber = Color(0xFFFF9F0A)

internal fun buildStatusColor(status: String, conclusion: String?): Color = when {
    conclusion == "success" -> BuildOkGreen
    conclusion == "failure" || conclusion == "cancelled" || conclusion == "timed_out" -> GitDelRed
    conclusion == "skipped" -> GitMetaGrey
    status == "in_progress" || status == "queued" || status == "waiting" -> BuildRunBlue
    else -> BuildWarnAmber
}

/**
 * [T-build-seat] Build sekmesi: Git panelinin derleme istasyonu.
 *
 * Soldaki model secici bu sekmeye aittir (sohbetin modelinden bagimsiz).
 * Kosular 8 sn'de bir yoklanir; biten kosu [BuildSeat] tarafindan bildirilir
 * ve "Neden basarisiz?" kisa bir model yorumu ister.
 */
@Composable
internal fun GitPanelBuild(
    sessionId: String,
    remote: String?,
    branch: String,
    providerRepository: ProviderRepository,
) {
    val context = LocalContext.current
    val state by BuildSeat.state.collectAsStateWithLifecycle()
    val seatCfg by BuildSeatStore.config.collectAsStateWithLifecycle()
    val cfg by providerRepository.config.collectAsStateWithLifecycle()

    val ownerRepo = remember(remote, seatCfg.remote) {
        CiActionsClient.parseOwnerRepo(seatCfg.remote ?: remote)
    }
    val watchBranch = seatCfg.branch?.takeIf { it.isNotBlank() } ?: branch
    var showModelPicker by remember { mutableStateOf(false) }

    LaunchedEffect(ownerRepo, watchBranch, seatCfg.autoWatch) {
        val or = ownerRepo
        if (or != null && seatCfg.autoWatch && watchBranch.isNotBlank()) {
            BuildSeat.watch(context, or.first, or.second, watchBranch)
        }
    }

    val pickedModelLabel = remember(cfg, seatCfg.modelEntryUuid) {
        val entry = seatCfg.modelEntryUuid?.let { id -> cfg.modelEntries.firstOrNull { it.uuid == id } }
            ?: cfg.modelEntries.firstOrNull { !it.isHidden }
        entry?.let { e ->
            val inst = cfg.instances.firstOrNull { it.id == e.providerInstanceId }?.label
            if (inst.isNullOrBlank()) e.baseModel.id else "$inst / ${e.baseModel.id}"
        }
    }
    val modelLabel = pickedModelLabel ?: stringResource(R.string.build_seat_model_none)

    Column(Modifier.fillMaxSize()) {
        // ── derleme modeli + izleme denetimi ─────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.build_seat_model),
                    fontSize = 11.sp,
                    color = GitMetaGrey,
                )
                Text(
                    modelLabel,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { showModelPicker = !showModelPicker },
                )
            }
            TextButton(onClick = { showModelPicker = !showModelPicker }) {
                Text(stringResource(if (showModelPicker) R.string.build_seat_model_close else R.string.build_seat_model_pick))
            }
        }
        if (showModelPicker) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = seatCfg.modelEntryUuid == null,
                    onClick = {
                        BuildSeatStore.setModelEntryUuid(null)
                        showModelPicker = false
                    },
                    label = { Text(stringResource(R.string.build_seat_model_default)) },
                )
                cfg.modelEntries.filter { !it.isHidden }.forEach { e ->
                    val inst = cfg.instances.firstOrNull { it.id == e.providerInstanceId }?.label.orEmpty()
                    FilterChip(
                        selected = seatCfg.modelEntryUuid == e.uuid,
                        onClick = {
                            BuildSeatStore.setModelEntryUuid(e.uuid)
                            showModelPicker = false
                        },
                        label = {
                            Text(
                                if (inst.isBlank()) e.baseModel.id else "$inst/${e.baseModel.id}",
                                maxLines = 1,
                            )
                        },
                    )
                }
            }
        }

        // ── durum satiri ──────────────────────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val active = state.runs.count { it.active }
            Text(
                text = when {
                    ownerRepo == null -> stringResource(R.string.build_no_github_remote)
                    state.tokenMissing -> stringResource(R.string.build_token_missing)
                    state.error != null -> state.error ?: ""
                    !state.watching -> stringResource(R.string.build_not_watching)
                    active > 0 -> stringResource(R.string.build_watching_active, active)
                    else -> stringResource(R.string.build_watching_idle)
                },
                fontSize = 12.sp,
                color = if (state.error != null || state.tokenMissing) GitDelRed else GitMetaGrey,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.watching) {
                TextButton(onClick = { BuildSeat.refresh(context) }) {
                    Text(stringResource(R.string.build_refresh))
                }
            } else if (ownerRepo != null && watchBranch.isNotBlank()) {
                TextButton(onClick = { BuildSeat.watch(context, ownerRepo.first, ownerRepo.second, watchBranch) }) {
                    Text(stringResource(R.string.build_watch_start))
                }
            }
        }

        if (state.detailRunId != null) {
            BuildRunDetail(
                state = state,
                onBack = { BuildSeat.closeDetail() },
                onExplain = { runId -> BuildSeat.explainFailure(context, providerRepository, runId) },
            )
            return@Column
        }

        HorizontalDivider(color = GitHairline.copy(alpha = 0.4f))

        if (state.runs.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (state.loading) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                } else {
                    Text(
                        stringResource(R.string.build_runs_empty),
                        fontSize = 13.sp,
                        color = GitMetaGrey,
                    )
                }
            }
            return@Column
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(state.runs, key = { it.id }) { run ->
                BuildRunRow(
                    run = run,
                    onOpen = { BuildSeat.loadJobs(context, run.id) },
                )
            }
        }
    }
}

@Composable
private fun BuildRunRow(run: CiActionsClient.Run, onOpen: () -> Unit) {
    val tint = buildStatusColor(run.status, run.conclusion)
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("●", color = tint, fontSize = 12.sp)
            Spacer(Modifier.width(8.dp))
            Text(
                run.name,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = run.conclusion ?: run.status,
                fontSize = 11.sp,
                color = tint,
            )
        }
        Text(
            text = buildString {
                append(run.branch.ifBlank { "-" })
                if (run.headSha.length >= 7) append(" · ").append(run.headSha.take(7))
                append(" · ").append(fmtRelative(run.updatedAtMs))
            },
            fontSize = 11.sp,
            color = GitMetaGrey,
            modifier = Modifier.padding(start = 20.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    HorizontalDivider(color = GitHairline.copy(alpha = 0.25f))
}

@Composable
private fun BuildRunDetail(
    state: BuildSeat.State,
    onBack: () -> Unit,
    onExplain: (Long) -> Unit,
) {
    val runId = state.detailRunId ?: return
    val run = state.runs.firstOrNull { it.id == runId }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) {
                Icon(m3Icon(Icons.AutoMirrored.Filled.ArrowBack), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.build_detail_back))
            }
            Text(
                text = run?.name ?: "",
                fontSize = 12.sp,
                color = GitMetaGrey,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        if (state.detailLoading) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.build_detail_loading), fontSize = 12.sp, color = GitMetaGrey)
            }
            return
        }
        state.detailError?.let {
            Text(it, color = GitDelRed, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(state.detailJobs, key = { it.id }) { job ->
                val tint = buildStatusColor(job.status, job.conclusion)
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("●", color = tint, fontSize = 12.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            job.name,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(job.conclusion ?: job.status, fontSize = 11.sp, color = tint)
                    }
                    job.steps.filter { it.conclusion == "failure" || it.conclusion == "cancelled" }.forEach { st ->
                        Text(
                            "  ✗ ${st.name}",
                            fontSize = 12.sp,
                            color = GitDelRed,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 18.dp, top = 2.dp),
                        )
                    }
                }
                HorizontalDivider(color = GitHairline.copy(alpha = 0.25f))
            }
            item {
                if (state.detailJobs.any { it.failed }) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = { onExplain(runId) },
                            enabled = !state.summarizing,
                        ) {
                            Text(
                                stringResource(
                                    if (state.summarizing) R.string.build_explaining else R.string.build_explain,
                                ),
                            )
                        }
                    }
                }
                if (state.summary.isNotBlank()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(stringResource(R.string.build_summary_title), fontSize = 11.sp, color = GitMetaGrey)
                        Spacer(Modifier.height(4.dp))
                        Text(state.summary, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

internal fun fmtRelative(ms: Long): String {
    if (ms <= 0L) return "-"
    val diff = (System.currentTimeMillis() - ms) / 1000
    return when {
        diff < 60 -> "${diff}s"
        diff < 3600 -> "${diff / 60}m"
        diff < 86400 -> "${diff / 3600}h"
        else -> "${diff / 86400}d"
    }
}
