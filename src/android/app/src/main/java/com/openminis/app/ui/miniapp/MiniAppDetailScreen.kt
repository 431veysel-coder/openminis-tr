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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.openminis.app.miniapp.MiniAppStorage
import com.openminis.app.miniapp.platform.MiniAppAudit
import com.openminis.app.miniapp.platform.MiniAppManifest
import com.openminis.app.miniapp.platform.MiniAppPermissionStore
import com.openminis.app.miniapp.platform.MiniAppPermissions
import com.openminis.app.miniapp.platform.MiniAppPlatformStore
import com.openminis.app.miniapp.platform.MiniAppSecretMask
import com.openminis.app.miniapp.platform.MiniAppSettingDef
import com.openminis.app.miniapp.platform.MiniAppSettings
import com.openminis.app.miniapp.platform.MiniAppVersions
import com.openminis.app.ui.theme.m3Icon
import org.json.JSONObject

/**
 * [T-miniapp-v2-detail] Uygulama detayı — v2 sözleşmesindeki sekmeler:
 * Genel · Ayarlar · Sürümler · Günlük.
 *
 * - **Ayarlar:** `settings` şemasından otomatik form (int/enum/bool/string) —
 *   kullanıcı ve ajan aynı `config/settings.json` dosyasını değiştirir.
 * - **Sürümler:** snapshot listesi + "geri dön".
 * - **Günlük:** son `MiniAppAudit` satırları (maskeli).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniAppDetailScreen(
    appId: String,
    onBack: () -> Unit,
    onOpenApp: (String) -> Unit = {},
    onOpenLogs: (String) -> Unit = {},
    onOpenPerms: (String) -> Unit = {},
) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    var tab by remember { mutableStateOf(0) }
    val record = remember(appId, tick) { MiniAppPlatformStore.get(context, appId) }
    val manifest = record?.manifest

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(manifest?.name ?: appId) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(m3Icon(Icons.AutoMirrored.Filled.ArrowBack), contentDescription = "Geri")
                    }
                },
                actions = {
                    IconButton(onClick = { tick++ }) {
                        Icon(m3Icon(Icons.Filled.Refresh), contentDescription = "Yenile")
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Genel") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Ayarlar") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Sürümler") })
                Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text("Günlük") })
            }
            when (tab) {
                0 -> DetailGeneralTab(
                    appId = appId, manifest = manifest, record = record,
                    onOpenApp = onOpenApp, onOpenLogs = onOpenLogs, onOpenPerms = onOpenPerms,
                )
                1 -> DetailSettingsTab(appId = appId, manifest = manifest, onSaved = { tick++ })
                2 -> DetailVersionsTab(appId = appId, manifest = manifest, onRolledBack = { tick++ })
                else -> DetailLogsTab(appId = appId, tick = tick)
            }
        }
    }
}

@Composable
private fun DetailGeneralTab(
    appId: String,
    manifest: MiniAppManifest?,
    record: MiniAppPlatformStore.Record?,
    onOpenApp: (String) -> Unit,
    onOpenLogs: (String) -> Unit,
    onOpenPerms: (String) -> Unit,
) {
    val context = LocalContext.current
    val met = remember(appId, record?.updatedAtMs) { MiniAppAudit.metrics(context, appId) }
    val st = remember(appId, record?.updatedAtMs) { MiniAppStorage.stats(context, appId) }
    val granted = remember(appId, record?.updatedAtMs) { MiniAppPermissionStore.granted(context, appId) }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(manifest?.name ?: appId, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                    Text("${manifest?.id ?: appId} · v${manifest?.version ?: "?"} (${manifest?.versionCode ?: 0}) · ${manifest?.ui ?: "?"}",
                        style = MaterialTheme.typography.labelSmall)
                    if (!manifest?.description.isNullOrBlank()) Text(manifest!!.description, style = MaterialTheme.typography.bodySmall)
                    Text("Kaynak: ${record?.source ?: "?"} · durum: ${when {
                        record == null -> "?"
                        record.suspended -> "ASKIDA"
                        !record.enabled -> "devre dışı"
                        else -> "aktif"
                    }}", style = MaterialTheme.typography.labelSmall)
                    Text("Kullanım: ${met.launches} açılış · ${met.crashes} çökme · ${met.calls} çağrı · ${met.denials} red",
                        style = MaterialTheme.typography.labelSmall)
                    Text("Dosya: ${st.fileCount} dosya / ${st.bytes / 1024} KB", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onOpenApp(appId) }) { Text("Aç") }
                OutlinedButton(onClick = { onOpenPerms(appId) }) { Text("İzinler") }
                OutlinedButton(onClick = { onOpenLogs(appId) }) { Text("Günlük") }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("İstenen izinler", fontWeight = FontWeight.Medium)
                    if (manifest?.permissions.isNullOrEmpty()) {
                        Text("İzin yok", style = MaterialTheme.typography.bodySmall)
                    } else {
                        manifest!!.permissions.forEach { p ->
                            val def = MiniAppPermissions.catalog[p]
                            val ok = p in granted
                            Text(
                                "${if (ok) "✓" else "✗"} $p (${def?.risk ?: "?"}) — ${def?.label ?: p}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    if (!manifest?.allowedHosts.isNullOrEmpty()) {
                        Text("Ağ hostları: ${manifest!!.allowedHosts.joinToString(", ")}",
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailSettingsTab(appId: String, manifest: MiniAppManifest?, onSaved: () -> Unit) {
    val context = LocalContext.current
    val defs = manifest?.settings ?: emptyList()
    // Kayıt sonrası üst ekran tick'i artırır; değerleri her kompozisyonda tazele.
    val saved = MiniAppSettings.effective(context, appId, manifest)
    if (defs.isEmpty()) {
        Text(
            "Bu uygulamanın ayar şeması yok (manifest `settings` alanı boş).",
            Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
        )
        return
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        items(defs, key = { it.key }) { d ->
            SettingRow(appId = appId, manifest = manifest, def = d, saved = saved, onSaved = onSaved)
        }
    }
}

@Composable
private fun SettingRow(
    appId: String,
    manifest: MiniAppManifest?,
    def: MiniAppSettingDef,
    saved: JSONObject,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(def.key, fontWeight = FontWeight.Medium)
            Text("${def.type}${if (def.min != null || def.max != null) " · ${def.min ?: "…"}..${def.max ?: "…"}" else ""}",
                style = MaterialTheme.typography.labelSmall)
            when (def.type) {
                "bool" -> {
                    var on by remember(appId, def.key) { mutableStateOf(saved.optBoolean(def.key, def.default == "true")) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = on, onCheckedChange = { v ->
                            on = v
                            val err = MiniAppSettings.set(context, appId, manifest, def.key, v)
                            if (err != null) Toast.makeText(context, err, Toast.LENGTH_SHORT).show() else onSaved()
                        })
                        Text(if (on) "açık" else "kapalı", style = MaterialTheme.typography.bodySmall)
                    }
                }
                "enum" -> {
                    val cur = saved.optString(def.key, def.default)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        def.values.forEach { v ->
                            AssistChip(
                                onClick = {
                                    val err = MiniAppSettings.set(context, appId, manifest, def.key, v)
                                    if (err != null) Toast.makeText(context, err, Toast.LENGTH_SHORT).show() else onSaved()
                                },
                                label = { Text(if (v == cur) "● $v" else v) },
                            )
                        }
                    }
                }
                "int" -> {
                    var text by remember(appId, def.key) { mutableStateOf(saved.optInt(def.key, def.default.toIntOrNull() ?: 0).toString()) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = text, onValueChange = { text = it },
                            modifier = Modifier.weight(1f), singleLine = true,
                        )
                        TextButton(onClick = {
                            val err = MiniAppSettings.set(context, appId, manifest, def.key, text)
                            if (err != null) Toast.makeText(context, err, Toast.LENGTH_LONG).show() else onSaved()
                        }) { Text("Kaydet") }
                    }
                }
                else -> {
                    var text by remember(appId, def.key) { mutableStateOf(saved.optString(def.key, def.default)) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = text, onValueChange = { text = it },
                            modifier = Modifier.weight(1f), singleLine = true,
                        )
                        TextButton(onClick = {
                            val err = MiniAppSettings.set(context, appId, manifest, def.key, text)
                            if (err != null) Toast.makeText(context, err, Toast.LENGTH_LONG).show() else onSaved()
                        }) { Text("Kaydet") }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailVersionsTab(appId: String, manifest: MiniAppManifest?, onRolledBack: () -> Unit) {
    val context = LocalContext.current
    val snaps = remember(appId, manifest?.versionCode) { MiniAppVersions.list(context, appId) }
    if (snaps.isEmpty()) {
        Text(
            "Henüz sürüm anlık görüntüsü yok. Uygulama güncellendiğinde önceki sürüm otomatik saklanır.",
            Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
        )
        return
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        item {
            Text("Şu an: v${manifest?.version ?: "?"} (${manifest?.versionCode ?: 0}) — en fazla 5 snapshot tutulur.",
                style = MaterialTheme.typography.labelSmall)
        }
        items(snaps) { s ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("v${s.version} (${s.versionCode})", fontWeight = FontWeight.Medium)
                        Text(MiniAppAudit.formatTime(s.atMs), style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = {
                        val rec = MiniAppPlatformStore.rollback(context, appId, s.versionCode)
                        if (rec == null) Toast.makeText(context, "Geri dönülemedi", Toast.LENGTH_SHORT).show()
                        else {
                            Toast.makeText(context, "v${s.versionCode} geri yüklendi", Toast.LENGTH_SHORT).show()
                            onRolledBack()
                        }
                    }) { Text("Geri dön") }
                }
            }
        }
    }
}

@Composable
private fun DetailLogsTab(appId: String, tick: Int) {
    val context = LocalContext.current
    val entries = remember(appId, tick) { MiniAppAudit.recent(context, appId, 100) }
    if (entries.isEmpty()) {
        Text("Günlük kaydı yok.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
        return
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        items(entries.asReversed()) { e ->
            Text(
                "${MiniAppAudit.formatTime(e.tsMs)} · ${e.kind}${if (e.denied) " · RED" else ""} · ${MiniAppSecretMask.mask(e.detail)}",
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
