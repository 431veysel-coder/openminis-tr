package com.openminis.app.ui.miniapp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import org.json.JSONObject

/**
 * [T-miniapp-platform] JSON layout → Compose bileşen kütüphanesi.
 *
 * Önceden stillendirilmiş bileşenler: Button, Card, TextField, List, Image,
 * Badge, Dialog, BottomSheet, Switch, Slider, ProgressBar, Chip, Tab, Menu.
 * Tema MaterialTheme'den gelir (açık/koyu otomatik). Erişilebilirlik: her
 * etkileşimli düğmede contentDescription = metin, min 48dp dokunma hedefi.
 */
@Composable
fun MiniAppLayoutRenderer(
    layout: JSONObject,
    modifier: Modifier = Modifier,
    appId: String = "",
    onAction: (String, Any?) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val localized = remember(layout, appId) {
        if (appId.isEmpty()) layout else com.openminis.app.miniapp.platform.MiniAppI18n.localizeJson(context, appId, layout)
    }
    MiniAppLayoutBody(localized, modifier, onAction)
}

@Composable
private fun MiniAppLayoutBody(
    layout: JSONObject,
    modifier: Modifier = Modifier,
    onAction: (String, Any?) -> Unit,
) {
    val title = layout.optString("title", "")
    val body = layout.optJSONArray("body")
    val root = layout.optJSONObject("root")
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (title.isNotEmpty()) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        }
        if (root != null) {
            RenderNode(root, onAction)
        } else if (body != null) {
            for (i in 0 until body.length()) {
                val n = body.optJSONObject(i) ?: continue
                RenderNode(n, onAction)
            }
        }
        if (root == null && (body == null || body.length() == 0)) {
            Text("Boş arayüz — minis.ui.setLayout(...) çağırın", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RenderNode(node: JSONObject, onAction: (String, Any?) -> Unit) {
    val anim = node.optString("animate", "")
    if (anim.isNotEmpty()) {
        AnimatedNode(anim) { RenderNodeCore(node, onAction) }
    } else {
        RenderNodeCore(node, onAction)
    }
}

/** [T-miniapp-platform] `animate: "fade" | "slide" | "scale"` — giriş animasyonu. */
@Composable
private fun AnimatedNode(spec: String, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val alpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(if (spec == "slide") 320 else 220),
        label = "miniapp_alpha",
    )
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (shown) 1f else if (spec == "scale") 0.9f else 1f,
        animationSpec = androidx.compose.animation.core.tween(260),
        label = "miniapp_scale",
    )
    Box(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
            },
    ) { content() }
}

@Composable
private fun RenderNodeCore(node: JSONObject, onAction: (String, Any?) -> Unit) {
    val visible = if (node.has("visible")) node.optBoolean("visible", true) else true
    if (!visible) return
    val id = node.optString("id", "")
    val type = node.optString("type", "text")
    val modifier = Modifier.fillMaxWidth()
    when (type) {
        "column" -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Children(node, onAction) }
        "row" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Children(node, onAction)
        }
        "text" -> {
            val big = node.optString("size", "body")
            Text(
                node.optString("text", ""),
                style = when (big) {
                    "title" -> MaterialTheme.typography.titleLarge
                    "subtitle" -> MaterialTheme.typography.titleMedium
                    "small" -> MaterialTheme.typography.bodySmall
                    else -> MaterialTheme.typography.bodyLarge
                },
                color = when (node.optString("color")) {
                    "danger" -> MaterialTheme.colorScheme.error
                    "accent" -> MaterialTheme.colorScheme.primary
                    "muted" -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> Color.Unspecified
                },
                textAlign = when (node.optString("align")) {
                    "center" -> TextAlign.Center
                    "end" -> TextAlign.End
                    else -> TextAlign.Start
                },
            )
        }
        "button" -> Button(
            onClick = { onAction(id, node.opt("value")) },
            modifier = Modifier.height(48.dp),
        ) { Text(node.optString("label", node.optString("text", "Buton"))) }
        "card" -> Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (node.optString("title").isNotEmpty()) {
                    Text(node.optString("title"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                if (node.optString("text").isNotEmpty()) {
                    Text(node.optString("text"), style = MaterialTheme.typography.bodyMedium)
                }
                Children(node, onAction)
            }
        }
        "textfield" -> {
            var value by remember(id) { mutableStateOf(node.optString("value", "")) }
            OutlinedTextField(
                value = value,
                onValueChange = { v -> value = v; onAction(id, v) },
                label = { Text(node.optString("label", "")) },
                placeholder = { if (node.optString("placeholder").isNotEmpty()) Text(node.optString("placeholder")) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = node.optBoolean("singleLine", true),
                keyboardOptions = KeyboardOptions.Default,
            )
        }
        "list" -> {
            val items = node.optJSONArray("items")
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (items != null) {
                    // [T-miniapp-platform] Büyük listeler: 100 satır çizilir, kalanı "+N daha" olarak özetlenir.
                    val shownCount = minOf(items.length(), 100)
                    for (i in 0 until shownCount) {
                        val it = items.optJSONObject(i) ?: continue
                        val itemId = it.optString("id", id)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clickable { onAction(itemId, it.opt("value")) }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(it.optString("title", it.optString("text", "")), style = MaterialTheme.typography.bodyLarge)
                                if (it.optString("subtitle").isNotEmpty()) {
                                    Text(it.optString("subtitle"), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (it.optString("trailing").isNotEmpty()) {
                                Text(it.optString("trailing"), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        if (i < shownCount - 1) HorizontalDivider()
                    }
                    if (items.length() > shownCount) {
                        Text("+${items.length() - shownCount} daha", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (node.optString("empty").isNotEmpty() && (items == null || items.length() == 0)) {
                    Text(node.optString("empty"), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        "image" -> {
            val src = node.optString("src", "")
            val h = node.optInt("height", 160).dp
            if (src.startsWith("http://") || src.startsWith("https://") || src.startsWith("file:")) {
                AsyncImage(model = src, contentDescription = node.optString("alt", "görsel"),
                    modifier = Modifier.fillMaxWidth().height(h))
            } else {
                Box(
                    Modifier.fillMaxWidth().height(h)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) { Text(node.optString("alt", src.ifEmpty { "görsel" })) }
            }
        }
        "badge" -> Surface(
            color = when (node.optString("color")) {
                "success" -> MaterialTheme.colorScheme.tertiaryContainer
                "danger" -> MaterialTheme.colorScheme.errorContainer
                "warn" -> MaterialTheme.colorScheme.secondaryContainer
                else -> MaterialTheme.colorScheme.primaryContainer
            },
            shape = RoundedCornerShape(50),
        ) {
            Text(node.optString("text", node.optString("label", "")),
                Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium)
        }
        "switch" -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(node.optString("label", ""), Modifier.weight(1f))
            Switch(
                checked = node.optBoolean("checked", node.optBoolean("value", false)),
                onCheckedChange = { onAction(id, it) },
            )
        }
        "slider" -> {
            val min = node.optDouble("min", 0.0).toFloat()
            val max = node.optDouble("max", 100.0).toFloat()
            val value = node.optDouble("value", min.toDouble()).toFloat().coerceIn(min, max)
            Column {
                if (node.optString("label").isNotEmpty()) Text(node.optString("label"))
                Slider(value = value, onValueChange = { onAction(id, it) }, valueRange = min..max)
                if (node.optString("suffix").isNotEmpty()) {
                    Text("${value.toInt()}${node.optString("suffix")}", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        "progress" -> {
            val p = node.optDouble("value", 0.0).toFloat().coerceIn(0f, 1f)
            Column {
                if (node.optString("label").isNotEmpty()) Text(node.optString("label"), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
            }
        }
        "chip" -> {
            val options = node.optJSONArray("options")
            val selected = node.optString("value", node.optString("selected", ""))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (options != null) {
                    for (i in 0 until options.length()) {
                        val o = options.optJSONObject(i)
                        val label = o?.optString("label") ?: options.optString(i)
                        val value = o?.optString("value") ?: label
                        FilterChip(selected = value == selected, onClick = { onAction(id, value) }, label = { Text(label) })
                    }
                } else {
                    FilterChip(selected = node.optBoolean("selected", false), onClick = { onAction(id, node.optString("value")) },
                        label = { Text(node.optString("label", node.optString("text", ""))) })
                }
            }
        }
        "tabs" -> {
            val tabs = node.optJSONArray("items") ?: node.optJSONArray("tabs")
            val selected = node.optInt("selected", 0)
            if (tabs != null && tabs.length() > 0) {
                TabRow(selectedTabIndex = selected.coerceIn(0, tabs.length() - 1)) {
                    for (i in 0 until tabs.length()) {
                        val t = tabs.optJSONObject(i)
                        Tab(selected = i == selected, onClick = { onAction(id, i) },
                            text = { Text(t?.optString("title") ?: tabs.optString(i)) })
                    }
                }
            }
        }
        "menu" -> {
            val items = node.optJSONArray("items")
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (items != null) for (i in 0 until items.length()) {
                    val it = items.optJSONObject(i) ?: continue
                    TextButton(onClick = { onAction(it.optString("id", id), it.opt("value")) }, modifier = Modifier.height(48.dp)) {
                        Text(it.optString("title", it.optString("text", "…")))
                    }
                }
            }
        }
        "divider" -> HorizontalDivider()
        "spacer" -> Spacer(Modifier.height(node.optInt("height", 12).dp))
        "dialog" -> {
            val open = node.optBoolean("open", node.optBoolean("visible", true))
            if (open) {
                AlertDialog(
                    onDismissRequest = { onAction(node.optString("dismissId", id), false) },
                    title = { Text(node.optString("title", "")) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (node.optString("text").isNotEmpty()) Text(node.optString("text"))
                            Children(node, onAction)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { onAction(node.optString("confirmId", id), true) }) {
                            Text(node.optString("confirmLabel", "Tamam"))
                        }
                    },
                    dismissButton = if (node.optString("cancelLabel").isNotEmpty()) {
                        { TextButton(onClick = { onAction(node.optString("cancelId", id), false) }) { Text(node.optString("cancelLabel")) } }
                    } else null,
                )
            }
        }
        "bottomsheet" -> {
            val open = node.optBoolean("open", node.optBoolean("visible", true))
            if (open) {
                AlertDialog(
                    onDismissRequest = { onAction(node.optString("dismissId", id), false) },
                    confirmButton = {},
                    title = { Text(node.optString("title", "")) },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (node.optString("text").isNotEmpty()) Text(node.optString("text"))
                            Children(node, onAction)
                        }
                    },
                )
            }
        }
        else -> Text(node.optString("text", ""), modifier = modifier)
    }
}

@Composable
private fun Children(node: JSONObject, onAction: (String, Any?) -> Unit) {
    val children = node.optJSONArray("children") ?: return
    for (i in 0 until children.length()) {
        val c = children.optJSONObject(i) ?: continue
        RenderNode(c, onAction)
    }
}
