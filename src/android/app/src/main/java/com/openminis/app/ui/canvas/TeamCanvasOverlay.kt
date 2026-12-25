package com.openminis.app.ui.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.openminis.app.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * [T-team-canvas] Tuvalin köşesindeki ekip görev katmanı.
 *
 * Manifest, ekibin kendisi tarafından `minis-team canvas open|update|sketch`
 * ile yazılır (`<workspace>/.canvas/team.json`): tasarımcı taslağı çizer, geliştirici
 * aynı `entry` dosyasının HTML'ini günceller; hangi rolün hangi işi hangi durumda
 * olduğu bu katmanda görünür. Tuval ile ekip çalışması arasındaki tek bağ bu dosya —
 * uygulama sandbox'a komut gitmez, yalnız aynı çalışma alanını okur.
 */
object TeamCanvasStore {

    @Serializable
    data class Task(
        val id: String = "",
        val title: String = "",
        val role: String = "",
        val stage: String = "observer",
        val status: String = "pending",
        val output: String = "",
        val file: String = "",
    )

    @Serializable
    data class Sketch(
        val role: String = "",
        val note: String = "",
        val file: String = "",
        val ts: Long = 0L,
    )

    @Serializable
    data class Manifest(
        val version: Int = 1,
        val task: String = "",
        val playbook: String = "",
        val entry: String = "designer/index.html",
        val tasks: List<Task> = emptyList(),
        val sketches: List<Sketch> = emptyList(),
    )

    const val PATH = ".canvas/team.json"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun file(workspaceDir: File): File = File(workspaceDir, PATH)

    fun load(workspaceDir: File): Manifest? {
        val f = file(workspaceDir)
        if (!f.isFile) return null
        return runCatching { json.decodeFromString(Manifest.serializer(), f.readText()) }.getOrNull()
            ?.takeIf { it.tasks.isNotEmpty() || it.task.isNotBlank() }
    }

    /** Durum → mevcut string kaynağı (yeni anahtar eklemeden 17 dil kapsaması korunur). */
    fun statusLabel(status: String): Int = when (status) {
        "active" -> R.string.team_kanban_doing
        "review" -> R.string.team_task_review
        "done" -> R.string.team_kanban_done
        else -> R.string.team_kanban_todo
    }

    fun statusTint(status: String): Color = when (status) {
        "active" -> Color(0xFF60A5FA)
        "review" -> Color(0xFFFBBF24)
        "done" -> Color(0xFF4ADE80)
        else -> Color(0xFF9CA3AF)
    }
}

@Composable
internal fun TeamCanvasOverlay(
    workspaceDir: File,
    reloadKey: Int = 0,
    modifier: Modifier = Modifier,
) {
    var manifest by remember(workspaceDir) { mutableStateOf(TeamCanvasStore.load(workspaceDir)) }
    // [T-team-canvas] Önce FileChangeHub'dan gelen reloadKey, yoksa 10 sn'lik yedek yoklama
    // (manifest'i yazan süreç inotify kapsamı dışında kalmış olabilir).
    LaunchedEffect(workspaceDir, reloadKey) {
        manifest = TeamCanvasStore.load(workspaceDir)
    }
    LaunchedEffect(workspaceDir) {
        while (true) {
            kotlinx.coroutines.delay(10_000L)
            manifest = TeamCanvasStore.load(workspaceDir)
        }
    }
    val m = manifest ?: return
    val visible = m.tasks.filter { it.status == "active" || it.status == "review" }.ifEmpty { m.tasks.take(3) }
    Column(
        modifier = modifier
            .widthIn(max = 208.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xCC111827))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = stringResource(R.string.team_edge_tab),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
        )
        visible.forEach { t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "●",
                    fontSize = 8.sp,
                    color = TeamCanvasStore.statusTint(t.status),
                    modifier = Modifier.padding(end = 4.dp),
                )
                Text(
                    text = t.role.ifBlank { t.id },
                    fontSize = 10.sp,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(TeamCanvasStore.statusLabel(t.status)),
                    fontSize = 9.sp,
                    color = TeamCanvasStore.statusTint(t.status),
                    maxLines = 1,
                )
            }
        }
        m.sketches.lastOrNull()?.let { sk ->
            Text(
                text = "✎ ${sk.note}",
                fontSize = 9.sp,
                color = Color(0xFFD1D5DB),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
