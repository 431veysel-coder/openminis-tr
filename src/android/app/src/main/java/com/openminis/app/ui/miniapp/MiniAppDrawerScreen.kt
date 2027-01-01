package com.openminis.app.ui.miniapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.R
import com.openminis.app.miniapp.MiniApp
import com.openminis.app.miniapp.MiniAppRunner
import com.openminis.app.miniapp.MiniAppStore
import com.openminis.app.miniapp.platform.MiniAppPlatformStore
import com.openminis.app.navigation.Routes
import com.openminis.app.ui.settings.SettingsScaffold
import com.openminis.app.uipatch.UiPatchIcons

/**
 * [T-mini-apps] Mini Uygulamalar Çekmecesi.
 *
 * Kullanıcının derlemeden eklediği mini uygulamaların simge ızgarası:
 * dokun → çalışır (prompt / rota / URL / kopya / sandbox komutu / başka
 * mini uygulama / araç). Uzun bas → düzenle/sil. "+" ile yeni eklenir.
 * Kalıcıdır (`files/miniapps/apps.json`) ve ajan `miniapp` aracıyla aynı
 * listeye yazar — kullanıcı ve yapay zekâ aynı çekmeceyi paylaşır.
 */
@Composable
internal fun MiniAppDrawerScreen(onBack: () -> Unit, onOpenPlatformApp: (String) -> Unit = {}) {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<MiniApp?>(null) }
    var creating by remember { mutableStateOf(false) }
    // [T-miniapp-library] AI ile mini uygulama üretme diyaloğu
    var aiBuild by remember { mutableStateOf(false) }
    // [T-miniapp-v2-templates] 10 hazır şablondan oluşturma diyaloğu
    var templatePick by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { MiniAppStore.ensureLoaded(context) }
    val all by MiniAppStore.apps.collectAsStateWithLifecycle()
    val shown = remember(all, version) { all.filter { it.enabled }.sortedBy { it.order } }

    SettingsScaffold(
        title = stringResource(R.string.miniapp_drawer_title),
        onBack = onBack,
        actions = {
            // [T-miniapp-library] AI ile yeni mini uygulama üret
            IconButton(onClick = { aiBuild = true }) {
                Icon(
                    imageVector = androidx.compose.material.icons.Icons.Filled.AutoAwesome,
                    contentDescription = stringResource(R.string.miniapp_ai_title),
                )
            }
            IconButton(onClick = { creating = true }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.miniapp_add))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.miniapp_drawer_subtitle),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
            )
            // [T-miniapp-library] AI ile üret düğmesi (büyük, göz önünde)
            androidx.compose.material3.Button(
                onClick = { aiBuild = true },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
                Icon(
                    imageVector = androidx.compose.material.icons.Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.miniapp_ai_build_button),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            // [T-miniapp-v2-templates] Şablondan oluştur (10 hazır şablon)
            androidx.compose.material3.OutlinedButton(
                onClick = { templatePick = true },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "Şablondan oluştur · 10 şablon",
                    fontSize = 13.sp,
                )
            }

            if (shown.isEmpty()) {
                Text(
                    text = stringResource(R.string.miniapp_empty),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            // [T-miniapp-04-kalan] v2 platform uygulamaları da çekmecede görünür:
            // yönetici ekranına gitmeden açılabilir (aktif + askıda olmayanlar).
            LaunchedEffect(Unit) { MiniAppPlatformStore.ensureLoaded(context) }
            val platformApps by MiniAppPlatformStore.apps.collectAsStateWithLifecycle()
            val v2 = remember(platformApps) { platformApps.filter { it.enabled && !it.suspended } }
            if (v2.isNotEmpty()) {
                Text(
                    text = "Platform uygulamaları · " + v2.size,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 2.dp),
                )
                v2.chunked(4).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.forEach { rec ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onOpenPlatformApp(rec.manifest.id) }
                                    .padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.secondaryContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = rec.manifest.name.take(2),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                                Text(
                                    text = rec.manifest.name,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
            // [T-miniapp-categories] kategori başlıklarıyla 4 sütunlu simge ızgarası
            val grouped = shown.groupBy { it.category.ifBlank { "Genel" } }
            grouped.forEach { (cat, apps) ->
                Text(
                    text = cat + " · " + apps.size,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 2.dp),
                )
                apps.chunked(4).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row.forEach { app ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { MiniAppRunner.run(context, app.id) }
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                                        RoundedCornerShape(14.dp),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = UiPatchIcons.forKey(app.icon),
                                    contentDescription = app.name,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            Text(
                                text = app.name,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                    repeat(4 - row.size) { Box(Modifier.weight(1f)) }
                }
                }
            }

            // [T-miniapp-library] workspace/shared içindeki HTML uygulamalarından ekle
            MiniAppLibrarySection(onAdded = { version++ })

            // Yönetim listesi (düzenle / sil / aç-kapat)
            if (all.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.miniapp_manage_title),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 6.dp),
                )
                all.sortedBy { it.order }.forEach { app ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .clickable { editing = app },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
                            Text(app.name, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                            val summary = if (app.kind == "web") storageSummary(context, app.id) else ""
                            Text(
                                text = "${app.kind} · ${app.category}" + (if (summary.isNotBlank()) " · $summary" else "") +
                                    (if (!app.enabled) " · off" else ""),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = {
                            MiniAppStore.setEnabled(context, app.id, !app.enabled)
                            version++
                        }) {
                            Text(stringResource(if (app.enabled) R.string.miniapp_disable else R.string.miniapp_enable))
                        }
                        TextButton(onClick = {
                            MiniAppStore.remove(context, app.id)
                            version++
                        }) { Text(stringResource(R.string.miniapp_delete)) }
                    }
                }
            }
        }
    }

    if (templatePick) {
        MiniAppTemplateDialog(
            onDismiss = { templatePick = false },
            onCreated = { id ->
                templatePick = false
                version++
                // Şablonla kurulan uygulama platform deposunda; detay sayfası açılır.
                onOpenPlatformApp(id)
            },
        )
    }

    if (aiBuild) {
        MiniAppAiBuildDialog(
            onDismiss = { aiBuild = false },
            onCreated = { app ->
                aiBuild = false
                version++
                // Üretilen uygulamayı hemen aç: kullanıcı arayüzü anında görsün.
                MiniAppRunner.run(context, app.id)
            },
        )
    }

    if (creating || editing != null) {
        MiniAppEditDialog(
            initial = editing,
            onDismiss = { creating = false; editing = null },
            onSave = { app ->
                MiniAppStore.add(context, app)
                creating = false; editing = null
                version++
            },
        )
    }
}

@Composable
private fun MiniAppEditDialog(
    initial: MiniApp?,
    onDismiss: () -> Unit,
    onSave: (MiniApp) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var desc by remember { mutableStateOf(initial?.desc ?: "") }
    var icon by remember { mutableStateOf(initial?.icon ?: "widgets") }
    var kind by remember { mutableStateOf(initial?.kind ?: "prompt") }
    var value by remember { mutableStateOf(initial?.value ?: "") }
    var args by remember { mutableStateOf(initial?.args ?: "") }
    var category by remember { mutableStateOf(initial?.category ?: "Genel") }
    var order by remember { mutableStateOf((initial?.order ?: 100).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial == null) R.string.miniapp_add else R.string.miniapp_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text(stringResource(R.string.miniapp_name)) },
                )
                OutlinedTextField(
                    value = desc, onValueChange = { desc = it }, maxLines = 2,
                    label = { Text(stringResource(R.string.miniapp_desc)) },
                )
                Text(stringResource(R.string.miniapp_kind), fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (k in listOf("prompt", "route", "url", "copy")) {
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k, fontSize = 10.sp) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (k in listOf("text", "miniapp", "shell", "tool", "web")) {
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k, fontSize = 10.sp) })
                    }
                }
                OutlinedTextField(
                    value = value, onValueChange = { value = it }, maxLines = 3,
                    label = { Text(stringResource(R.string.miniapp_value)) },
                )
                OutlinedTextField(
                    value = args, onValueChange = { args = it }, singleLine = true,
                    label = { Text(stringResource(R.string.miniapp_args)) },
                )
                Text(stringResource(R.string.miniapp_icon), fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (ic in listOf("widgets", "bolt", "chat", "code", "search", "settings", "star", "play")) {
                        FilterChip(selected = icon == ic, onClick = { icon = ic }, label = { Text(ic, fontSize = 9.sp) })
                    }
                }
                OutlinedTextField(
                    value = category, onValueChange = { category = it }, singleLine = true,
                    label = { Text(stringResource(R.string.miniapp_category)) },
                )
                OutlinedTextField(
                    value = order, onValueChange = { order = it.filter { ch -> ch.isDigit() } }, singleLine = true,
                    label = { Text(stringResource(R.string.miniapp_order)) },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val base = initial ?: MiniApp(id = "", name = name.trim(), desc = desc, icon = icon, kind = kind, value = value)
                    onSave(
                        base.copy(
                            name = name.trim(), desc = desc.trim(), icon = icon, kind = kind,
                            value = value.trim(), args = args.trim(), category = category.trim(),
                            order = order.toIntOrNull() ?: 100,
                        )
                    )
                },
                enabled = name.isNotBlank() && value.isNotBlank(),
            ) { Text(stringResource(R.string.miniapp_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.miniapp_cancel)) }
        },
    )
}
