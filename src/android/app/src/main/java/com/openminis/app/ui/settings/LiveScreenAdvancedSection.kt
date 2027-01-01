package com.openminis.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.screenuse.live.LiveFrameContract
import com.openminis.app.screenuse.live.LiveInterventionPrefs
import com.openminis.app.screenuse.live.LiveModelCatalog
import com.openminis.app.vscreen.VscreenBackgroundPrefs

/**
 * [T-canli-ekran-05-arayuz] "Canlı ekran" gelişmiş ayarları:
 * model seçici (tüm sağlayıcılar), ses, akış (fps/ölçek), sanal ekran arka plan.
 *
 * Model listesi [LiveModelCatalog] üzerinden gelir — Gemini'ye özel değil,
 * kullanıcının eklediği her sağlayıcı görünür.
 */
@Composable
internal fun LiveScreenAdvancedSection(context: android.content.Context, onChanged: () -> Unit) {
    var tick by remember { mutableStateOf(0) }
    var pickModel by remember { mutableStateOf(false) }

    val overrideId = remember(tick) { LiveInterventionPrefs.modelOverride(context) }
    val catalog = remember(tick) { LiveModelCatalog.list(context) }
    val currentLabel = remember(tick) { resolveModelLabel(catalog, overrideId) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Canlı model ve akış", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)

        // Model seçici
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Model", fontSize = 13.sp)
                Text(currentLabel, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { pickModel = true }) { Text("Model seç") }
        }

        // Ses
        val voice = remember(tick) { LiveInterventionPrefs.voiceName(context) }
        Text("Ses", fontSize = 13.sp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            listOf("Puck", "Charon", "Kore", "Fenrir", "Aoede").forEach { v ->
                FilterChip(
                    selected = voice == v,
                    onClick = { LiveInterventionPrefs.setVoiceName(context, v); tick++; onChanged() },
                    label = { Text(v, fontSize = 12.sp) },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }

        // Akış: kare aralığı
        val interval = remember(tick) { LiveInterventionPrefs.frameIntervalMs(context) }
        Text("Kare aralığı", fontSize = 13.sp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            listOf(100L, 250L, 400L, 1000L).forEach { ms ->
                FilterChip(
                    selected = interval == ms,
                    onClick = { LiveInterventionPrefs.setFrameIntervalMs(context, ms); tick++; onChanged() },
                    label = { Text("$ms ms", fontSize = 12.sp) },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }

        // Akış: ölçek
        val scale = remember(tick) { LiveInterventionPrefs.frameScale(context) }
        Text("Kare ölçeği", fontSize = 13.sp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            listOf(0.3f, 0.45f, 0.6f, 0.8f).forEach { s ->
                FilterChip(
                    selected = kotlin.math.abs(scale - s) < 0.02f,
                    onClick = { LiveInterventionPrefs.setFrameScale(context, s); tick++; onChanged() },
                    label = { Text("${(s * 100).toInt()}%", fontSize = 12.sp) },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }
        Text(
            "Sınırlar: aralık 100–1000 ms · ölçek 0.2–1.0 · JPEG 40–90 (" +
                "şu an ${LiveFrameContract.fromPrefs(interval, scale, LiveInterventionPrefs.jpegQuality(context)).intervalMs} ms)",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Sanal ekran arka plan (K3: varsayılan açık)
        var vscreenBg by remember(tick) { mutableStateOf(VscreenBackgroundPrefs.enabled(context)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Sanal ekran (arka plan)", fontSize = 13.sp)
                Text(
                    if (vscreenBg) "Açık — uygulama arka plandayken de sanal ekran kullanılabilir."
                    else "Kapalı — yeni sanal ekran açılmaz, açıklar kapanır.",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = vscreenBg, onCheckedChange = { on ->
                vscreenBg = on
                // [T-canli-ekran-06-vscreen] kapatınca açık sanal ekranlar destroy edilir
                com.openminis.app.vscreen.VscreenBackgroundLifecycle.applyPref(context, on)
                tick++; onChanged()
            })
        }
    }

    if (pickModel) {
        AlertDialog(
            onDismissRequest = { pickModel = false },
            title = { Text("Canlı model seç") },
            text = {
                if (catalog.isEmpty()) {
                    Text("Canlı için uygun model yok. Ayarlar → Sağlayıcılar'dan bir sağlayıcı ekleyin.")
                } else {
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(catalog, key = { it.uuid }) { e ->
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text("${e.displayName} — ${e.providerInstanceLabel}", fontSize = 13.sp)
                                Text(
                                    "${e.laneLabel} · ${if (e.readsPixels) "ekranı görür" else "ağaç metni"} · " +
                                        "${if (e.canHear) "sesli" else "ses yok"}",
                                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TextButton(onClick = {
                                        LiveInterventionPrefs.setModelOverride(context, e.uuid)
                                        pickModel = false
                                        tick++
                                        onChanged()
                                    }) { Text("Seç") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    LiveInterventionPrefs.setModelOverride(context, "")
                    pickModel = false
                    tick++
                    onChanged()
                }) { Text("Otomatik") }
            },
            dismissButton = { TextButton(onClick = { pickModel = false }) { Text("Kapat") } },
        )
    }
}

/** Seçili model etiketi: katalogda varsa "ad — sağlayıcı (hat)", yoksa "otomatik". */
private fun resolveModelLabel(catalog: List<LiveModelCatalog.Entry>, overrideId: String): String {
    if (overrideId.isBlank()) return "Otomatik (kullanılabilir ilk uygun model)"
    val e = catalog.firstOrNull { it.uuid == overrideId || it.modelId == overrideId }
    return if (e != null) "${e.displayName} — ${e.providerInstanceLabel} (${e.laneLabel})"
    else "Seçim bulunamadı: ${overrideId.take(8)} (katalogda yoksa otomatik kullanılır)"
}
