package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.offload.ShizukuCapabilityMatrix
import com.openminis.app.offload.ShizukuManager
import com.openminis.app.offload.ShizukuState
import com.openminis.app.offload.PrivilegeSnapshot

/**
 * [T-shizuku-health-card] Shizuku sağlık kartı + yetenek matrisi satırları.
 *
 * Durum `ShizukuManager.snapshot` → `PrivilegeSnapshot` → `bestTier()/hint()/summary`
 * zincirinden gelir; yetenek satırları `ShizukuCapabilityMatrix.routeFor` ile
 * yol etiketi ve yıkıcı işareti taşır. Selftest yalnız **okuma** yeteneklerini
 * çalıştırır (yıkıcı olanlara dokunmaz).
 */
@Composable
internal fun ShizukuHealthCard(modifier: Modifier = Modifier) {
    val snap by ShizukuManager.snapshot.collectAsStateWithLifecycle()

    val state = when (snap.state) {
        ShizukuManager.State.READY -> ShizukuState.READY
        ShizukuManager.State.NOT_RUNNING, ShizukuManager.State.NEED_PERMISSION -> ShizukuState.INSTALLED_NOT_RUNNING
        ShizukuManager.State.NOT_INSTALLED -> ShizukuState.NOT_INSTALLED
    }
    val privilege = PrivilegeSnapshot(
        rootAvailable = false,
        shizukuInstalled = snap.state != ShizukuManager.State.NOT_INSTALLED,
        shizukuRunning = snap.state == ShizukuManager.State.READY || snap.state == ShizukuManager.State.NEED_PERMISSION,
        shizukuGranted = snap.state == ShizukuManager.State.READY,
    )
    val line = ShizukuCapabilityMatrix.stateLine(state, suAvailable = false)
    val grouped = remember(state) { ShizukuCapabilityMatrix.grouped(state, suAvailable = false) }
    var attempts by remember { mutableStateOf<List<com.openminis.app.offload.PrivilegeAttempt>>(emptyList()) }
    val stats = remember(attempts) { com.openminis.app.offload.summarizeAttempts(attempts, window = 14) }

    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(line.first, style = MaterialTheme.typography.titleSmall)
        Text(line.second, style = MaterialTheme.typography.bodySmall)
        Text(privilege.summary, style = MaterialTheme.typography.labelSmall)

        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = {
                // Okuma yetenekleri: selftest yalnız pm_list + settings_get çalıştırır.
                val cmds = listOf(
                    ShizukuCapabilityMatrix.byId("pm_list") to "pm list packages",
                    ShizukuCapabilityMatrix.byId("settings_get") to "settings get global airplane_mode_on",
                )
                val now = System.currentTimeMillis()
                attempts = attempts + cmds.mapNotNull { (cap, cmd) ->
                    if (cap == null || ShizukuCapabilityMatrix.validateCommand(cmd) != null) return@mapNotNull null
                    val r = runCatching { ShizukuManager.runProcess(cmd.split(" ").toTypedArray(), timeoutMs = 5_000L) }.getOrNull()
                    val ok = r != null && r.exitCode == 0
                    com.openminis.app.offload.PrivilegeAttempt(
                        ok = ok, atMs = now, command = cmd,
                        error = if (ok) "" else com.openminis.app.offload.explainPrivilegeError(r?.combined.orEmpty()),
                    )
                }
            }) { Text("Yetenek testi çalıştır") }
            if (stats.attempts > 0) {
                Text("${stats.successes}/${stats.attempts} başarılı", style = MaterialTheme.typography.labelSmall)
            }
        }
        if (stats.lastError.isNotBlank()) {
            Text(stats.lastError, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
        attempts.takeLast(5).reversed().forEach { a ->
            Text(
                (if (a.ok) "✓ " else "✗ ") + a.command,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
            )
        }

        // Yetenek listesi: yol etiketi + yıkıcı işareti.
        ShizukuCapabilityMatrix.CAPABILITIES.forEach { cap ->
            val route = ShizukuCapabilityMatrix.routeFor(cap, state, suAvailable = false)
            val warn = if (ShizukuCapabilityMatrix.needsConfirm(cap)) " · dikkat" else ""
            Text(
                "${cap.title} — ${route.label}$warn",
                style = MaterialTheme.typography.bodySmall,
                color = if (route == com.openminis.app.offload.ShizukuRoute.NONE) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
}
