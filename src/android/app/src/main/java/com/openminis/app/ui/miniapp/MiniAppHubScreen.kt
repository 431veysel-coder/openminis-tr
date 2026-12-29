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
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.R
import com.openminis.app.miniapp.platform.MiniAppEcosystem
import com.openminis.app.miniapp.platform.MiniAppPermissionStore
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
    // [T-ecosystem-gate] 01.2: açma kapısı — eksik bağımlılık/izin varsa diyalog.
    var blockersFor by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    // [T-ecosystem-contributions] deeplink katkısı: sistem handler ile aç.
    var deeplinkToOpen by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(deeplinkToOpen) {
        deeplinkToOpen?.let { url ->
            runCatching { android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).also { context.startActivity(it) } }
            deeplinkToOpen = null
        }
    }

    fun openGuarded(rec: MiniAppPlatformStore.Record) {
        val granted = MiniAppPermissionStore.granted(context, rec.manifest.id)
        val blockers = MiniAppEcosystem.openBlockers(rec, apps, granted)
        if (blockers.isEmpty()) {
            MiniAppPlatformStore.markOpened(context, rec.manifest.id)
            onOpenApp(rec.manifest.id)
        } else {
            blockersFor = rec.manifest.id to blockers
        }
    }

    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    var sort by remember { mutableStateOf(MiniAppEcosystem.Sort.RECENT) }
    val categories = remember(apps) { MiniAppEcosystem.categories(apps) }
    // Dışa açım / katkı / eksik bağımlılık rozetleri — kayıt başına bir kez hesaplanır.
    val ecosystem = remember(apps) {
        apps.associate { r ->
            r.manifest.id to Triple(
                r.manifest.ecoExports.size,
                r.manifest.ecoContributes.size,
                MiniAppEcosystem.missingRequirements(r, apps).size,
            )
        }
    }
    val pendingPerms = remember(apps) {
        apps.associate { r -> r.manifest.id to r.manifest.permissions.count { it !in MiniAppPermissionStore.granted(context, r.manifest.id) && it != "background" } }
    }
    val installed = remember(apps, query, category, sort) { MiniAppEcosystem.query(apps, query, category, sort) }
    // [T-ecosystem-contributions] 01.4: katkı yüzeyi — etkin uygulamaların contributes listesi.
    val contributions = remember(apps) { MiniAppEcosystem.contributions(apps) }

    // [T-ecosystem-gate] 01.2: engel diyaloğu (nedenler + yalnız izinse "Yine de aç")
    blockersFor?.let { (id, blockers) ->
        val hard = blockers.any { it.startsWith("eksik bağımlılık") || it.contains("askıda") || it.contains("kapalı") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { blockersFor = null },
            title = { Text("Açılamıyor") },
            text = {
                Column {
                    blockers.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    blockersFor = null
                    if (!hard) onOpenApp(id)
                }) { Text(if (hard) "Tamam" else "Yine de aç") }
            },
            dismissButton = {
                if (!hard) {
                    androidx.compose.material3.TextButton(onClick = { blockersFor = null; onOpenPerms(id) }) { Text("İzinleri aç") }
                }
            },
        )
    }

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
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Ara: ad, açıklama, kategori") },
                )
            }
            if (categories.size > 1) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { category = null }) { Text(if (category == null) "• Tümü" else "Tümü") }
                        categories.take(3).forEach { c ->
                            TextButton(onClick = { category = if (category == c) null else c }) {
                                Text(if (category == c) "• $c" else c)
                            }
                        }
                        TextButton(onClick = {
                            sort = when (sort) {
                                MiniAppEcosystem.Sort.RECENT -> MiniAppEcosystem.Sort.NAME
                                MiniAppEcosystem.Sort.NAME -> MiniAppEcosystem.Sort.INSTALLED
                                MiniAppEcosystem.Sort.INSTALLED -> MiniAppEcosystem.Sort.VERSION
                                MiniAppEcosystem.Sort.VERSION -> MiniAppEcosystem.Sort.RECENT
                            }
                        }) {
                            Text(when (sort) {
                                MiniAppEcosystem.Sort.RECENT -> "↓ Son kullanılan"
                                MiniAppEcosystem.Sort.NAME -> "↓ Ad"
                                MiniAppEcosystem.Sort.INSTALLED -> "↓ Kurulum"
                                MiniAppEcosystem.Sort.VERSION -> "↓ Sürüm"
                            })
                        }
                    }
                }
            }
            item {
                Text("Kurulu uygulamalar (${installed.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            if (contributions.isNotEmpty()) {
                item {
                    Text("Katkılar", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                items(contributions, key = { it.second.kind + ":" + it.second.id + ":" + it.first.manifest.id }) { (rec, c) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(
                            "＋ ", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(c.title.ifBlank { c.id }, style = MaterialTheme.typography.bodyMedium)
                            Text("${rec.manifest.name} · ${c.kind}", style = MaterialTheme.typography.labelSmall)
                        }
                        if (c.kind == "deeplink" && c.deeplink.isNotBlank()) {
                            TextButton(onClick = { deeplinkToOpen = c.deeplink }) { Text("Aç") }
                        }
                    }
                }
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
                            IconButton(onClick = {
                                MiniAppPlatformStore.setFavorite(context, rec.manifest.id, rec.favoriteAtMs <= 0L)
                            }) {
                                Icon(
                                    m3Icon(if (rec.favoriteAtMs > 0L) Icons.Filled.Star else Icons.Filled.StarBorder),
                                    contentDescription = if (rec.favoriteAtMs > 0L) "Favoriden çıkar" else "Favoriye ekle",
                                )
                            }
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
                        val eco = ecosystem[rec.manifest.id]
                        val pend = pendingPerms[rec.manifest.id] ?: 0
                        if (eco != null && (eco.first > 0 || eco.second > 0 || eco.third > 0) || pend > 0) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (eco != null && eco.first > 0) Text("⇄ ${eco.first} dışa açım", style = MaterialTheme.typography.labelSmall)
                                if (eco != null && eco.second > 0) Text("＋ ${eco.second} katkı", style = MaterialTheme.typography.labelSmall)
                                if (eco != null && eco.third > 0) Text("⚠ ${eco.third} eksik bağımlılık", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                                if (pend > 0) Text("🔒 $pend izin onayı bekliyor", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(onClick = { openGuarded(rec) }) { Text("Aç") }
                            TextButton(onClick = { onOpenPerms(rec.manifest.id) }) { Text("İzinler") }
                        }
                    }
                }
            }
        }
    }
}
