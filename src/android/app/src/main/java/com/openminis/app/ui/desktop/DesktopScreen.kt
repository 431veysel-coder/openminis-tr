package com.openminis.app.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.R
import com.openminis.app.desktop.DesktopAccessController
import com.openminis.app.desktop.DesktopEvents
import com.openminis.app.desktop.DesktopPrefs
import com.openminis.app.desktop.DesktopWindowRouter
import com.openminis.app.desktop.DesktopLayoutStore
import com.openminis.app.desktop.DesktopWindowStore
import com.openminis.app.miniapp.platform.MiniAppPlatformStore
import com.openminis.app.miniapp.platform.MiniAppProduction
import com.openminis.app.ui.theme.m3Icon
import kotlinx.coroutines.delay

/**
 * [T-miniapp-platform] Mobil masaüstü (hibrit).
 *
 * Üstte durum şeridi (saat + sayımlar), altında yapay zekâ ekran erişimi
 * anahtarları (görme / kullanma / aynı anda / yansıtma + global canlı kapı),
 * ardından ikon ızgarası: Sohbet, Uygulamalarım, Terminal, Üretim, kurulu
 * MiniApp'ler, Linux uygulamaları. En altta sohbet/MiniApp olaylarından gelen
 * "son olaylar" şeridi.
 *
 * Hibrit: arayüz Compose, çalıştırma PRoot terminali; ekran erişimi ise hem bu
 * ekranın anahtarları hem de uygulama genelinin canlı ekran kapısıyla denetlenir.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DesktopScreen(
    onBack: () -> Unit,
    onOpenChat: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenProduction: () -> Unit,
    onOpenApp: (String) -> Unit,
    onRunCommand: (String) -> Unit,
) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val events by DesktopEvents.events.collectAsStateWithLifecycle()
    var clock by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<MiniAppPlatformStore.Record>>(emptyList()) }
    var linuxApps by remember { mutableStateOf<List<MiniAppProduction.LinuxApp>>(emptyList()) }
    var builds by remember { mutableStateOf<List<MiniAppProduction.BuildArtifact>>(emptyList()) }
    var access by remember { mutableStateOf(DesktopAccessController.state(context)) }

    DisposableEffect(Unit) {
        DesktopWindowStore.visible = true
        onDispose { DesktopWindowStore.visible = false }
    }
    // [T-desktop-layout-store] İkon düzeni kalıcı: yeni uygulama boş hücreye, kaldırılan düşer.
    var layout by remember { mutableStateOf<List<com.openminis.app.desktop.DesktopItem>>(emptyList()) }
    androidx.compose.runtime.LaunchedEffect(apps) {
        if (apps.isNotEmpty()) {
            layout = DesktopLayoutStore.sync(
                context,
                apps.map { "miniapp:${it.manifest.id}" to it.manifest.name },
            )
        } else {
            layout = DesktopLayoutStore.load(context)
        }
    }

    fun activate(kind: String, target: String, label: String) {
        val t = DesktopWindowRouter.resolve(kind, target, label) ?: return
        when {
            t.route != null && kind == "miniapp" -> onOpenApp(target)
            t.route != null && kind == "chat" -> onOpenChat()
            t.route != null && kind == "apps" -> onOpenApps()
            t.route != null && kind == "production" -> onOpenProduction()
            t.route != null && kind == "terminal" -> onOpenTerminal()
            t.command != null -> onRunCommand(t.command)
        }
    }

    LaunchedEffect(Unit) {
        DesktopEvents.ensureLoaded(context)
        DesktopEvents.push(context, "Masaüstü açıldı")
        while (true) {
            clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
            delay(15_000)
        }
    }
    LaunchedEffect(tick) {
        apps = MiniAppPlatformStore.all(context).take(8)
        linuxApps = MiniAppProduction.listLinuxApps(context)
        builds = MiniAppProduction.listBuilds(context, limit = 5)
        access = DesktopAccessController.state(context)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.desktop_title)) },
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
      Box(Modifier.fillMaxSize().padding(pad)) {
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            item { DesktopTaskbar() }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(clock.ifBlank { "--:--" }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                        Text("MiniApp: ${apps.size} · Linux: ${linuxApps.size} · Derleme: ${builds.size}",
                            style = MaterialTheme.typography.bodySmall)
                        Text(
                            "Yapay zekâ erişimi: görme ${if (access.canAiView) "AÇIK" else "KAPALI"} · kullanma ${if (access.canAiControl) "AÇIK" else "KAPALI"} · aynı anda ${if (access.concurrent) "AÇIK" else "KAPALI"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Yapay zekâ ekran erişimi", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        ToggleRow(
                            title = stringResource(R.string.desktop_ai_view),
                            checked = access.aiView,
                            onChange = { DesktopPrefs.setAiView(context, it); tick++ },
                        )
                        ToggleRow(
                            title = stringResource(R.string.desktop_ai_control),
                            checked = access.aiControl,
                            onChange = { DesktopPrefs.setAiControl(context, it); tick++ },
                        )
                        ToggleRow(
                            title = stringResource(R.string.desktop_concurrent),
                            checked = access.concurrent,
                            onChange = { DesktopPrefs.setConcurrent(context, it); tick++ },
                        )
                        ToggleRow(
                            title = stringResource(R.string.desktop_mirror),
                            checked = access.mirror,
                            onChange = { DesktopPrefs.setMirror(context, it); tick++ },
                        )
                        ToggleRow(
                            title = stringResource(R.string.desktop_live_gate),
                            checked = access.liveGate,
                            onChange = { DesktopAccessController.setLiveGate(context, it); tick++ },
                        )
                        if (access.pauseOnScreenOff) {
                            Text("Ekran kapanınca yapay zekâ ekran işlemi duraklatılır (ayarlardan kapatılabilir).",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            item {
                Text("Uygulamalar", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopTile("Sohbet", Icons.Filled.Chat) { DesktopWindowStore.open("chat", "", "Sohbet") }
                    DesktopTile("Uygulamalarım", Icons.Filled.Apps) { DesktopWindowStore.open("apps", "", "Uygulamalarım") }
                    DesktopTile("Terminal", Icons.Filled.Terminal) { DesktopWindowStore.open("terminal", "", "Terminal") }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopTile("Üretim", Icons.Filled.Build) { DesktopWindowStore.open("production", "", "Üretim") }
                }
            }

            if (apps.isNotEmpty()) {
                item {
                    Text("MiniApp'ler", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    apps.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { rec2 ->
                                DesktopTile(rec2.manifest.name.take(12), Icons.Filled.Apps) {
                                    layout = DesktopLayoutStore.touch(context, "miniapp:${rec2.manifest.id}")
                                    DesktopWindowStore.open("miniapp", rec2.manifest.id, rec2.manifest.name)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }

            if (linuxApps.isNotEmpty()) {
                item {
                    Text("Linux uygulamaları", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    linuxApps.forEach { app ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                DesktopWindowStore.open("linux", app.id, app.name)
                            }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(m3Icon(Icons.Filled.Terminal), contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(app.name, style = MaterialTheme.typography.bodyLarge)
                                if (app.desc.isNotEmpty()) Text(app.desc, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            item {
                Text("Son olaylar", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                if (events.isEmpty()) {
                    Text("Henüz olay yok — sohbetten ya da MiniApp'lerden gelen işler buraya yansır.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    events.reversed().forEach { line ->
                        Text(line, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            }
        }
        // [T-miniapp-platform] açık pencereler katmanı (sürükle/küçült/kapat)
        DesktopWindowLayer(onActivate = { kind, target, label -> activate(kind, target, label) })
      }
    }
}

@Composable
private fun ToggleRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun DesktopTile(label: String, icon: ImageVector, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .size(width = 96.dp, height = 84.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(m3Icon(icon), contentDescription = label, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
    }
}
