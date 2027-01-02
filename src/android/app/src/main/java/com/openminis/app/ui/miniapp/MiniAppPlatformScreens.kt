package com.openminis.app.ui.miniapp

import android.widget.Toast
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.openminis.app.miniapp.MiniAppStorage
import com.openminis.app.miniapp.platform.MiniAppAudit
import com.openminis.app.miniapp.platform.MiniAppEcosystem
import com.openminis.app.miniapp.platform.MiniAppLayoutStore
import com.openminis.app.miniapp.platform.MiniAppPackage
import com.openminis.app.miniapp.platform.MiniAppPermissionStore
import com.openminis.app.miniapp.platform.MiniAppPermissions
import com.openminis.app.miniapp.platform.MiniAppPlatformStore
import com.openminis.app.miniapp.platform.MiniAppRuntimeHost
import com.openminis.app.miniapp.platform.MiniAppSamples
import com.openminis.app.miniapp.platform.MiniAppTestRunner
import com.openminis.app.ui.theme.m3Icon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [T-miniapp-platform] Kullanıcı için MiniApp yöneticisi. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniAppManagerScreen(
    onBack: () -> Unit,
    onOpenApp: (String) -> Unit,
    onOpenLogs: (String) -> Unit = {},
    onOpenDetail: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(tick) { MiniAppPlatformStore.ensureLoaded(context) }
    val apps by MiniAppPlatformStore.apps.collectAsStateWithLifecycle()
    var lastTest by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("MiniApp Yöneticisi") },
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
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            item {
                Button(onClick = {
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { MiniAppSamples.installAll(context) }
                        tick++
                        Toast.makeText(context, "$n örnek MiniApp kuruldu", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Örnekleri kur") }
                lastTest?.let { t ->
                    Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text(t, Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
                // [FIX-export-toggle] Global ekosistem anahtarı: kapatılınca hiçbir apps.call çalışmaz.
                val ecosystemOn = remember(tick) { MiniAppPlatformStore.isEcosystemCallEnabled(context) }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Uygulamalar arası çağrı", style = MaterialTheme.typography.bodyMedium)
                        Text(if (ecosystemOn) "açık — apps.call çalışır" else "kapalı — apps.call E_ECOSYSTEM_OFF",
                            style = MaterialTheme.typography.labelSmall)
                    }
                    Switch(checked = ecosystemOn, onCheckedChange = { v ->
                        MiniAppPlatformStore.setEcosystemCallEnabled(context, v); tick++
                    })
                }
            }
            if (apps.isEmpty()) {
                item {
                    Text("Kurulu MiniApp yok. Mağazadan örnek kurabilir ya da ajana 'bana bir MiniApp yaz' diyebilirsin.",
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            items(apps, key = { it.manifest.id }) { rec ->
                val id = rec.manifest.id
                val m = rec.manifest
                val perm = remember(id, tick) { MiniAppPermissionStore.granted(context, id) }
                val met = remember(id, tick) { MiniAppAudit.metrics(context, id) }
                val st = remember(id, tick) { MiniAppStorage.stats(context, id) }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                                Text("${m.id} · v${m.version} (${m.versionCode}) · ${m.ui} · ${rec.source}",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                            Switch(checked = rec.enabled && !rec.suspended, onCheckedChange = { on ->
                                MiniAppPlatformStore.setEnabled(context, id, on); tick++
                            })
                        }
                        if (m.description.isNotEmpty()) Text(m.description, style = MaterialTheme.typography.bodySmall)
                        val permText = if (m.permissions.isEmpty()) "izin yok" else m.permissions.joinToString(", ") { p ->
                            (if (p in perm) "" else "✗ ") + p
                        }
                        Text("İzinler: $permText", style = MaterialTheme.typography.labelSmall)
                        Text("Kullanım: ${met.launches} açılış · ${met.crashes} çökme · ${met.calls} çağrı · ${met.denials} red · ${st.fileCount} dosya / ${st.bytes / 1024} KB",
                            style = MaterialTheme.typography.labelSmall)
                        if (rec.suspended) Text("ASKIDA — açılamaz", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                        // [FIX-export-toggle] Dışa açımlar: her export ayrı açılıp kapatılabilir
                        if (m.ecoExports.isNotEmpty()) {
                            Text("Dışa açımlar (${m.ecoExports.size})", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                            m.ecoExports.forEach { ex ->
                                val on = MiniAppEcosystem.isExportEnabled(rec, ex)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(ex.id + (if (ex.title.isNotEmpty()) " — ${ex.title}" else ""), style = MaterialTheme.typography.bodySmall)
                                        if (ex.permission.isNotEmpty()) Text("izin: ${ex.permission}", style = MaterialTheme.typography.labelSmall)
                                    }
                                    Switch(checked = on, onCheckedChange = { v ->
                                        MiniAppPlatformStore.setExportEnabled(context, id, ex.id, v); tick++
                                    })
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { onOpenApp(id) }) { Text("Aç") }
                            OutlinedButton(onClick = { onOpenDetail(id) }) { Text("Ayrıntı") }
                            TextButton(onClick = {
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) { MiniAppTestRunner.run(context, id) }
                                    lastTest = "${m.name}: ${r.summary()}"
                                }
                            }) { Text("Test") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = {
                                scope.launch {
                                    val out = withContext(Dispatchers.IO) { runCatching { MiniAppPackage.export(context, id) } }
                                    Toast.makeText(context, out.getOrNull()?.let { "Paket: ${it.absolutePath}" } ?: "Dışa aktarılamadı: ${out.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                                }
                            }) { Icon(m3Icon(Icons.Filled.Share), null); Text(" Dışa aktar") }
                            TextButton(onClick = { onOpenLogs(id) }) { Text("Günlük") }
                            TextButton(onClick = { MiniAppPlatformStore.setSuspended(context, id, !rec.suspended); tick++ }) {
                                Text(if (rec.suspended) "Sürdür" else "Askıya al")
                            }
                            TextButton(onClick = { MiniAppPlatformStore.clearData(context, id); tick++ }) { Text("Veriyi sil") }
                            TextButton(onClick = {
                                MiniAppRuntimeHost.close(context, id)
                                MiniAppPlatformStore.uninstall(context, id); tick++
                            }) { Icon(m3Icon(Icons.Filled.Delete), null); Text(" Kaldır") }
                        }
                    }
                }
            }
        }
    }
}

/** [T-miniapp-platform] Mağaza / keşif ekranı — önerilen örnek MiniApp'ler. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniAppStoreScreen(onBack: () -> Unit, onOpenApp: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    val installed = remember(tick) { MiniAppPlatformStore.all(context).map { it.manifest.id }.toSet() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("MiniApp Mağazası") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(m3Icon(Icons.AutoMirrored.Filled.ArrowBack), contentDescription = "Geri") }
                },
            )
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp)) {
            item {
                Text("Önerilen MiniApp'ler — tek dokunuşla kur, aç veya kaldır.",
                    style = MaterialTheme.typography.bodyMedium)
            }
            items(MiniAppSamples.CATALOG, key = { it.id }) { item ->
                val isInstalled = item.id in installed
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                        Text(item.desc, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AssistChip(onClick = {}, label = { Text(item.category) })
                            if (item.permissions.isNotEmpty()) {
                                AssistChip(onClick = {}, label = { Text("${item.permissions.size} izin") })
                            }
                        }
                        // [T-miniapp-v2-store] Kurulum oncesi izin ozeti: risk seviyesi
                        // (normal/dikkat/yuksek) + kaynak/imza durumu kullaniciya gorunur.
                        if (item.permissions.isNotEmpty()) {
                            val risky = item.permissions.mapNotNull {
                                com.openminis.app.miniapp.platform.MiniAppPermissions.catalog[it]
                            }.sortedBy { it.risk }
                            Text(
                                "İzinler: " + risky.joinToString(", ") { d ->
                                    "${d.key} (${d.risk})"
                                },
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        // [T-miniapp-04-kalan] imza durumu artık bilgi satırı değil:
                        // kurulu örnekte diskteki kod ile kayıttaki HMAC karşılaştırılır.
                        val sigState = remember(item.id, tick, isInstalled) {
                            MiniAppSamples.signatureState(context, item.id)
                        }
                        Text(
                            "Kaynak: yerleşik örnek · imza: $sigState",
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!isInstalled) {
                                Button(onClick = {
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) { MiniAppSamples.install(context, item.id) }
                                        tick++
                                        Toast.makeText(context, if (ok) "${item.name} kuruldu" else "Kurulamadı", Toast.LENGTH_SHORT).show()
                                    }
                                }) { Icon(m3Icon(Icons.Filled.Add), null); Text(" Kur") }
                            } else {
                                Button(onClick = { onOpenApp(item.id) }) { Icon(m3Icon(Icons.Filled.PlayArrow), null); Text(" Aç") }
                                OutlinedButton(onClick = {
                                    MiniAppRuntimeHost.close(context, item.id)
                                    MiniAppPlatformStore.uninstall(context, item.id); tick++
                                }) { Text("Kaldır") }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** [T-miniapp-platform] İzin yönetimi — kullanıcı sonradan açar/kapatır. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniAppPermissionScreen(appId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val manifest = remember(appId) { MiniAppPlatformStore.manifest(context, appId) }
    val granted = remember(appId, tick) { MiniAppPermissionStore.granted(context, appId) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("İzinler — ${manifest?.name ?: appId}") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(m3Icon(Icons.AutoMirrored.Filled.ArrowBack), contentDescription = "Geri") }
                },
            )
        },
    ) { pad ->
        val keys = remember { MiniAppPermissions.catalog.keys.toList() }
        LazyColumn(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(keys, key = { it }) { key ->
                val def = MiniAppPermissions.catalog[key]!!
                val requested = manifest?.permissions?.contains(key) == true
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(def.label + if (requested) " · manifest" else "", fontWeight = FontWeight.Medium)
                        Text("${def.key} (${def.risk}) — ${def.desc}", style = MaterialTheme.typography.labelSmall)
                    }
                    Switch(checked = key in granted, onCheckedChange = { on ->
                        if (on) MiniAppPermissionStore.grant(context, appId, listOf(key))
                        else MiniAppPermissionStore.revoke(context, appId, key)
                        tick++
                    })
                }
            }
        }
    }
}

/** [T-miniapp-platform] Layout (JSON→Compose) uygulamasını çalıştıran ekran. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniAppLayoutScreen(appId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val layouts by MiniAppLayoutStore.layouts.collectAsStateWithLifecycle()
    val manifest = remember(appId) { MiniAppPlatformStore.manifest(context, appId) }
    var error by remember { mutableStateOf<String?>(null) }
    var ready by remember { mutableStateOf(false) }
    var reloadTick by remember { mutableStateOf(0) }
    LaunchedEffect(appId, reloadTick) {
        val host = MiniAppRuntimeHost.open(context, appId)
        error = if (host == null) {
            MiniAppRuntimeHost.lastOpenError(appId)
                ?: "Uygulama açılamadı (devre dışı olabilir ya da main.js hatalı)"
        } else host.lastError
        ready = true
    }
    // [T-miniapp-platform] hot reload: main.js / manifest.json değişince uygulamayı yeniden yükle.
    LaunchedEffect(appId) {
        fun stamp(): Long {
            val dir = com.openminis.app.miniapp.MiniAppStorage.appDir(context, appId)
            val entry = com.openminis.app.miniapp.MiniAppStorage.appDir(context, appId)
            return listOf(java.io.File(dir, "manifest.json"), java.io.File(entry, "main.js"))
                .sumOf { it.lastModified() * 31 + it.length() }
        }
        var last = stamp()
        while (true) {
            kotlinx.coroutines.delay(1200)
            val now = stamp()
            if (now != last) {
                last = now
                MiniAppRuntimeHost.close(context, appId)
                reloadTick++
            }
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(manifest?.name ?: appId) },
                navigationIcon = {
                    IconButton(onClick = { MiniAppRuntimeHost.close(context, appId); onBack() }) {
                        Icon(m3Icon(Icons.AutoMirrored.Filled.ArrowBack), contentDescription = "Geri")
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            val layout = layouts[appId] ?: MiniAppLayoutStore.get(appId)
            when {
                error != null -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Hata: $error", color = MaterialTheme.colorScheme.error)
                    Button(onClick = {
                        error = null
                        val host = MiniAppRuntimeHost.restart(context, appId)
                        if (host == null) {
                            error = MiniAppRuntimeHost.lastOpenError(appId) ?: "Uygulama yeniden başlatılamadı"
                        } else {
                            error = host.lastError
                        }
                    }) { Text("Yeniden başlat") }
                }
                layout == null -> Text(if (ready) "Arayüz hazırlanıyor…" else "Yükleniyor…", Modifier.padding(16.dp))
                else -> MiniAppLayoutRenderer(layout, Modifier.fillMaxSize(), appId = appId) { id, value ->
                    MiniAppRuntimeHost.dispatchAction(context, appId, id, value)
                }
            }
        }
    }
}
