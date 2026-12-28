package com.openminis.app.ui.miniapp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.miniapp.platform.MiniAppPlatformStore
import com.openminis.app.miniapp.platform.MiniAppProduction
import com.openminis.app.miniapp.platform.MiniAppShortcuts
import com.openminis.app.ui.theme.m3Icon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [T-miniapp-platform] Uygulama Üretim bölümü.
 *
 * MiniApp'ten büyük işlerin kapısı:
 *  - **Derleme paketleri** (`shared/builds/`): APK/AAB/binary/zip çıktıları
 *  - **Linux uygulamaları** (`shared/linux-apps/`): PRoot ortamında üretilen
 *    uygulamalar, terminalde çalıştırılır
 *  - **Ana ekran kısayolu**: MiniApp veya Linux uygulaması için launcher ikonu
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniAppProductionScreen(
    onBack: () -> Unit,
    onRunCommand: (String) -> Unit,
    onOpenApp: (String) -> Unit = {},
) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    var builds by remember { mutableStateOf<List<MiniAppProduction.BuildArtifact>>(emptyList()) }
    var linuxApps by remember { mutableStateOf<List<MiniAppProduction.LinuxApp>>(emptyList()) }
    var apps by remember { mutableStateOf<List<MiniAppPlatformStore.Record>>(emptyList()) }
    LaunchedEffect(tick) {
        val (b, l, a) = withContext(Dispatchers.IO) {
            Triple(MiniAppProduction.listBuilds(context), MiniAppProduction.listLinuxApps(context), MiniAppPlatformStore.all(context))
        }
        builds = b
        linuxApps = l
        apps = a
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.miniapp_production_title)) },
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
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            item {
                Text("Derleme paketleri (shared/builds) · ${builds.size}",
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            if (builds.isEmpty()) {
                item {
                    Text("Henüz derleme çıktısı yok. Ajan derleme yapınca çıktıyı /var/minis/shared/builds/ altına koyar.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(builds, key = { it.relPath }) { b ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(b.name, fontWeight = FontWeight.SemiBold)
                        Text("${b.kind} · ${MiniAppProduction.formatBytes(b.bytes)} · ${MiniAppProduction.formatTime(b.modifiedAt)}",
                            style = MaterialTheme.typography.labelSmall)
                        Text("shared/builds/${b.relPath}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("build", "/var/minis/shared/builds/${b.relPath}"))
                                Toast.makeText(context, "Yol kopyalandı", Toast.LENGTH_SHORT).show()
                            }) { Text("Yolu kopyala") }
                            TextButton(onClick = {
                                runCatching {
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, "/var/minis/shared/builds/${b.relPath}")
                                    }
                                    context.startActivity(Intent.createChooser(send, "Paylaş"))
                                }
                            }) { Text("Paylaş") }
                        }
                    }
                }
            }

            item {
                Text("Linux uygulamaları (shared/linux-apps) · ${linuxApps.size}",
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            if (linuxApps.isEmpty()) {
                item {
                    Text("Linux ortamında üretilen uygulamalar buraya konur: shared/linux-apps/<id>/app.json + run.sh.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(linuxApps, key = { it.id }) { app ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(app.name, fontWeight = FontWeight.SemiBold)
                        if (app.desc.isNotEmpty()) Text(app.desc, style = MaterialTheme.typography.bodySmall)
                        Text("${app.id} · ${app.category}", style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(onClick = { onRunCommand(MiniAppProduction.runCommand(app)) }) { Text("Çalıştır") }
                            OutlinedButton(onClick = {
                                val ok = MiniAppShortcuts.pinLinuxApp(context, app)
                                Toast.makeText(context, if (ok) "Kısayol istendi" else "Kısayol desteklenmiyor", Toast.LENGTH_SHORT).show()
                            }) { Text("Kısayol") }
                        }
                    }
                }
            }

            item {
                Text("Ana ekran kısayolu — MiniApp'ler",
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            items(apps, key = { it.manifest.id }) { rec ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(rec.manifest.name, Modifier.weight(1f))
                        TextButton(onClick = { onOpenApp(rec.manifest.id) }) { Text("Aç") }
                        TextButton(onClick = {
                            val ok = MiniAppShortcuts.pinMiniApp(context, rec.manifest.id, rec.manifest.name)
                            Toast.makeText(context, if (ok) "Kısayol istendi" else "Kısayol desteklenmiyor", Toast.LENGTH_SHORT).show()
                        }) { Text("Kısayol") }
                    }
                }
            }
        }
    }
}
