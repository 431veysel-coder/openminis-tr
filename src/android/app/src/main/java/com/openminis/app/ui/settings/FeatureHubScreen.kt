package com.openminis.app.ui.settings

import android.net.Uri
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.openminis.app.R

/**
 * [T-feature-hub] "Minis X Ultra Özellikler" — tek ekranda tüm özellikler.
 *
 * Amaç: eklenen her özelliği (canlı ekran, canlı müdahale, ekip, git paneli,
 * tema, evrim motoru ...) buradan tek bakışta görmek, açıp kapatmak, ilgili
 * ekranına tek dokunuşla gitmek. Gerçek durum `FeatureRegistry`'deki tercih
 * anahtarlarından okunur; burada kopya tutulmaz.
 */
@Composable
internal fun FeatureHubScreen(
    onBack: () -> Unit,
    onOpenRoute: (String) -> Unit = {},
) {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    // [T-feature-hub] 08.2: toplu işlem menüsü + 5 sn "Geri al" şeridi.
    var menuOpen by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf<Map<String, Boolean>?>(null) }

    fun snapshot(): Map<String, Boolean> =
        FeatureRegistry.ALL.associate { it.id to runCatching { it.isOn(context) }.getOrDefault(false) }

    fun restore(snap: Map<String, Boolean>) {
        snap.forEach { (id, on) -> FeatureRegistry.ALL.firstOrNull { it.id == id }?.setOn?.invoke(context, on) }
        undo = null
        version++
    }

    fun applyBulk(turnOn: Boolean) {
        val before = snapshot()
        FeatureRegistry.ALL.filter { it.switchable }.forEach { f ->
            val cur = runCatching { f.isOn(context) }.getOrDefault(false)
            if (cur != turnOn) f.setOn(context, turnOn)
        }
        version++
        undo = before
    }

    fun resetDefaults() {
        val before = snapshot()
        FeatureRegistry.ALL.forEach { f -> if (f.switchable) f.setOn(context, f.defaultOn) }
        version++
        undo = before
    }

    // [T-feature-hub] şerit 5 sn sonra kendiliğinden kapanır
    androidx.compose.runtime.LaunchedEffect(undo) {
        if (undo != null) {
            kotlinx.coroutines.delay(5_000)
            undo = null
        }
    }

    SettingsScaffold(
        title = stringResource(R.string.feature_hub_title),
        onBack = onBack,
        actions = {
            Box {
                TextButton(onClick = { menuOpen = true }) { Text("⋯") }
                androidx.compose.material3.DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    TextButton(onClick = { menuOpen = false; applyBulk(true) }) { Text("Tümünü aç") }
                    TextButton(onClick = { menuOpen = false; applyBulk(false) }) { Text("Tümünü kapat") }
                    TextButton(onClick = { menuOpen = false; confirmReset = true }) { Text("Varsayılana sıfırla") }
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            // [T-feature-hub] Geri al şeridi (5 sn) + sıfırlama onayı
            undo?.let { snap ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Değişiklik uygulandı.", fontSize = 12.sp, modifier = Modifier.weight(1f))
                    androidx.compose.material3.TextButton(onClick = { restore(snap) }) { Text("Geri al") }
                }
            }
            if (confirmReset) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirmReset = false },
                    title = { Text("Varsayılana sıfırla") },
                    text = { Text("Tüm özellikler varsayılan değerlerine dönecek. Emin misiniz?") },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = { confirmReset = false; resetDefaults() }) { Text("Sıfırla") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = { confirmReset = false }) { Text("Vazgeç") }
                    },
                )
            }
            Text(
                text = stringResource(R.string.feature_hub_subtitle),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 10.dp),
            )

            var query by remember { mutableStateOf("") }
            var onlyOn by remember { mutableStateOf(false) }
            // [T-feature-hub] Saf filtre/arama modülü (FeatureBundles.kt) — ekran yalnız çizer.
            val toggles = remember(version) {
                FeatureRegistry.ALL.map { f ->
                    FeatureToggle(
                        id = f.id,
                        title = context.getString(f.titleRes),
                        description = context.getString(f.descRes),
                        category = context.getString(f.category.labelRes),
                        on = runCatching { f.isOn(context) }.getOrDefault(false),
                        switchable = f.switchable,
                        route = f.route,
                    )
                }
            }
            val visibleIds = remember(toggles, query, onlyOn) {
                FeatureHub.filter(toggles, query, onlyOn = onlyOn).map { it.id }.toSet()
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                singleLine = true,
                label = { Text("Özellik ara") },
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = onlyOn,
                    onClick = { onlyOn = !onlyOn },
                    label = { Text("Yalnız açık") },
                )
                Text(
                    text = "${visibleIds.size} sonuç",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            FeatureCategory.entries.forEach { cat ->
                val items = remember(version, cat, visibleIds) {
                    FeatureRegistry.byCategory(cat).filter { it.id in visibleIds }
                }
                if (items.isEmpty()) return@forEach
                Text(
                    text = stringResource(cat.labelRes),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 6.dp),
                )
                items.forEach { feature ->
                    val on = remember(version) { runCatching { feature.isOn(context) }.getOrDefault(false) }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    if (feature.switchable) {
                                        runCatching { feature.setOn(context, !on) }
                                        version++
                                    } else {
                                        feature.route?.let { onOpenRoute(it) }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(feature.titleRes),
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(feature.descRes),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (feature.switchable) {
                                Switch(
                                    checked = on,
                                    onCheckedChange = { want ->
                                        runCatching { feature.setOn(context, want) }
                                        version++
                                    },
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = stringResource(R.string.feature_hub_open),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                    if (feature.route != null && feature.switchable) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 8.dp, bottom = 4.dp)
                                .clickable { onOpenRoute(feature.route!!) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Spacer(Modifier.width(2.dp))
                            Text(
                                text = stringResource(R.string.feature_hub_open_settings),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** `minis://route/<route>` deep link'i ile rota açar (ChatQuickAccess.openRoute ile aynı yol). */
internal fun openFeatureRoute(context: android.content.Context, route: String) {
    runCatching {
        val uri = Uri.parse("minis://route/" + Uri.encode(route))
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        context.startActivity(intent)
    }
}
