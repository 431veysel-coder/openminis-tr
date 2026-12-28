package com.openminis.app.ui.miniapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.R
import com.openminis.app.miniapp.platform.MiniAppPlatformStore
import com.openminis.app.ui.theme.m3Icon

/**
 * [T-miniapp-platform] "Uygulamalarım" merkezi — sohbet üst çubuğundaki
 * butondan (minis://apps) açılan tek giriş noktası.
 *
 * Buradan: kurulu uygulamaları aç, yeni uygulama üret, mağazaya git, yönetici
 * ve üretim bölümüne geç. Üretim bölümü derleme paketleri + Linux uygulamaları
 * + ana ekran kısayollarını içerir.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniAppHubScreen(
    onBack: () -> Unit,
    onOpenApp: (String) -> Unit,
    onOpenManager: () -> Unit,
    onOpenStore: () -> Unit,
    onOpenCreate: () -> Unit,
    onOpenProduction: () -> Unit,
    onOpenPerms: (String) -> Unit = {},
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MiniAppPlatformStore.ensureLoaded(context) }
    val apps by MiniAppPlatformStore.apps.collectAsStateWithLifecycle()
    val installed = remember(apps) { apps }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.miniapp_hub_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(m3Icon(Icons.AutoMirrored.Filled.ArrowBack), contentDescription = "Geri")
                    }
                },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.miniapp_hub_subtitle), style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onOpenCreate) {
                                Icon(m3Icon(Icons.Filled.Add), null)
                                Text(" " + stringResource(R.string.miniapp_hub_create))
                            }
                            OutlinedButton(onClick = onOpenStore) { Text(stringResource(R.string.miniapp_hub_store)) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onOpenManager) { Text(stringResource(R.string.miniapp_hub_manager)) }
                            OutlinedButton(onClick = onOpenProduction) { Text(stringResource(R.string.miniapp_hub_production)) }
                        }
                        Text(
                            "Sohbette \"bana bir uygulama yap\" dediğinde ajan buraya bir MiniApp yazar; izinleri onaylayınca açılır.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item {
                Text("Kurulu uygulamalar (${installed.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            if (installed.isEmpty()) {
                item {
                    Text("Henüz kurulu uygulama yok. \"Uygulama üret\" ile başla ya da mağazadan örnek kur.",
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            items(installed, key = { it.manifest.id }) { rec ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(rec.manifest.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                                Text("${rec.manifest.id} · v${rec.manifest.version} · ${rec.manifest.ui} · ${rec.manifest.quota.storageKB}KB/${rec.manifest.quota.totalKB}KB",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                            if (!rec.enabled || rec.suspended) {
                                Text(if (rec.suspended) "askıda" else "kapalı", color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (rec.manifest.description.isNotEmpty()) {
                            Text(rec.manifest.description, style = MaterialTheme.typography.bodySmall)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(onClick = { onOpenApp(rec.manifest.id) }) { Text("Aç") }
                            TextButton(onClick = { onOpenPerms(rec.manifest.id) }) { Text("İzinler") }
                        }
                    }
                }
            }
        }
    }
}
