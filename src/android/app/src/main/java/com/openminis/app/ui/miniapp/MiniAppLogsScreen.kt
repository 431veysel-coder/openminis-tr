package com.openminis.app.ui.miniapp

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.openminis.app.miniapp.platform.MiniAppAudit
import com.openminis.app.miniapp.platform.MiniAppPlatformStore
import com.openminis.app.ui.theme.m3Icon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [T-miniapp-platform] MiniApp günlük ekranı — ağ istekleri, cihaz aracı
 * çağrıları, izin reddi girişimleri, çökme kayıtları ve çökme raporu paylaşımı.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniAppLogsScreen(appId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val manifest = remember(appId) { MiniAppPlatformStore.manifest(context, appId) }
    var tick by remember { mutableStateOf(0) }
    var entries by remember { mutableStateOf<List<MiniAppAudit.Entry>>(emptyList()) }
    var metrics by remember { mutableStateOf(MiniAppAudit.metrics(context, appId)) }
    LaunchedEffect(appId, tick) {
        val (e, m) = withContext(Dispatchers.IO) {
            MiniAppAudit.recent(context, appId, 150) to MiniAppAudit.metrics(context, appId)
        }
        entries = e.reversed()
        metrics = m
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Günlük — ${manifest?.name ?: appId}") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(m3Icon(Icons.AutoMirrored.Filled.ArrowBack), contentDescription = "Geri") }
                },
                actions = {
                    IconButton(onClick = { tick++ }) { Icon(m3Icon(Icons.Filled.Refresh), contentDescription = "Yenile") }
                },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Çökme raporu", style = MaterialTheme.typography.titleMedium)
                        Text("Açılış: ${metrics.launches} · Çökme: ${metrics.crashes} · Çağrı: ${metrics.calls} · Red: ${metrics.denials}",
                            style = MaterialTheme.typography.bodySmall)
                        Text("Ortalama başlangıç: ${metrics.avgStartMs} ms · Son çökme: ${metrics.lastCrash.ifBlank { "—" }}",
                            style = MaterialTheme.typography.bodySmall)
                        Button(onClick = {
                            val report = buildString {
                                appendLine("MiniApp çökme raporu")
                                appendLine("id: $appId")
                                appendLine("sürüm: ${manifest?.version ?: "?"} (${manifest?.versionCode ?: 0})")
                                appendLine("açılış: ${metrics.launches}, çökme: ${metrics.crashes}, çağrı: ${metrics.calls}, izin reddi: ${metrics.denials}")
                                appendLine("son çökme: ${metrics.lastCrash.ifBlank { "—" }}")
                                appendLine("son olaylar:")
                                entries.take(30).forEach { e -> appendLine("  ${MiniAppAudit.formatTime(e.tsMs)} [${e.kind}] ${e.detail}") }
                            }
                            runCatching {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "MiniApp çökme raporu: $appId")
                                    putExtra(Intent.EXTRA_TEXT, report)
                                }
                                context.startActivity(Intent.createChooser(send, "Çökme raporunu paylaş"))
                            }
                        }) { Icon(m3Icon(Icons.Filled.Share), null); Text(" Raporu paylaş") }
                    }
                }
            }
            if (entries.isEmpty()) {
                item { Text("Henüz olay yok.", style = MaterialTheme.typography.bodyMedium) }
            }
            items(entries.size, key = { i -> entries[i].tsMs.toString() + i }) { i ->
                val e = entries[i]
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text(MiniAppAudit.formatTime(e.tsMs), style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(end = 8.dp))
                    Text(
                        "[${e.kind}] ${e.detail}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (e.denied) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}
