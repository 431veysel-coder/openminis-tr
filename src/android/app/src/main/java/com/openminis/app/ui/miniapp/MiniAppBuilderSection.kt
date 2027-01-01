package com.openminis.app.ui.miniapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.R
import com.openminis.app.miniapp.MiniApp
import com.openminis.app.miniapp.MiniAppBuilder
import com.openminis.app.miniapp.MiniAppLibrary
import com.openminis.app.miniapp.MiniAppStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [T-miniapp-library] "AI ile üret" diyaloğu: kullanıcı ne istediğini yazar
 * (ör. "bir hesap makinesi" / "bir not defteri"), model tek dosyalık HTML
 * üretir, kaydedilir ve görüntüleyici açılır.
 */
@Composable
internal fun MiniAppAiBuildDialog(
    onDismiss: () -> Unit,
    onCreated: (MiniApp) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var prompt by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.miniapp_ai_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.miniapp_ai_hint),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 4,
                    label = { Text(stringResource(R.string.miniapp_ai_prompt)) },
                    enabled = !busy,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.miniapp_ai_name)) },
                    enabled = !busy,
                )
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(R.string.miniapp_ai_working),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                error?.let {
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = prompt.isNotBlank() && !busy,
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                MiniAppBuilder.generate(context, prompt.trim(), name.trim())
                            }
                        }.onSuccess { app ->
                            busy = false
                            onCreated(app)
                        }.onFailure { e ->
                            busy = false
                            error = e.message ?: "Üretim başarısız"
                        }
                    }
                },
            ) { Text(stringResource(R.string.miniapp_ai_generate)) }
        },
        dismissButton = {
            TextButton(onClick = { if (!busy) onDismiss() }) {
                Text(stringResource(R.string.miniapp_cancel))
            }
        },
    )
}

/**
 * [T-miniapp-library] Kütüphaneden ekle: workspace / shared içindeki HTML
 * sitelerini tarar; tek dokunuşla çekmeceye "uygulama" olarak ekler.
 */
@Composable
internal fun MiniAppLibrarySection(onAdded: (MiniApp) -> Unit) {
    val context = LocalContext.current
    var scanTick by remember { mutableStateOf(0) }
    val candidates = remember(scanTick) { MiniAppLibrary.scan(context) }
    val scope = rememberCoroutineScope()

    if (candidates.isEmpty()) return
    Text(
        text = stringResource(R.string.miniapp_library_title),
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 4.dp),
    )
    candidates.take(12).forEach { c ->
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
                Text(c.name, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    text = (if (c.isShared) "shared · " else "workspace · ") + c.htmlPath.takeLast(48),
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = {
                val res = MiniAppLibrary.addAsMiniApp(context, c)
                res.getOrNull()?.let { onAdded(it) }
                scanTick++
            }) { Text(stringResource(R.string.miniapp_library_add)) }
        }
    }
}

/**
 * [T-miniapp-v2-templates] "Şablondan oluştur" diyaloğu — 10 hazır şablon
 * ızgarası. Seçilen şablon `MiniAppTemplates.scaffold` ile platform deposuna
 * kurulur (kendi izinleriyle) ve uygulamanın detay/çalıştırma ekranı açılır.
 */
@Composable
internal fun MiniAppTemplateDialog(
    onDismiss: () -> Unit,
    onCreated: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val labels = mapOf(
        "layout" to "Layout (Compose) iskeleti",
        "web" to "Web (HTML) iskeleti",
        "note" to "Notlar",
        "todo" to "Yapılacaklar",
        "clock" to "Kronometre",
        "calc" to "Hesap makinesi",
        "habit" to "Alışkanlık takibi",
        "form" to "Form",
        "weather" to "Hava durumu",
        "record" to "Ses kaydı",
    )

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Şablondan oluştur") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Uygulama adı (boşsa şablon adı)") },
                    enabled = !busy,
                )
                com.openminis.app.miniapp.platform.MiniAppTemplates.names().forEach { tpl ->
                    androidx.compose.material3.OutlinedButton(
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            busy = true
                            error = null
                            scope.launch {
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                        val title = name.trim().ifBlank { labels[tpl] ?: tpl }
                                        val id = "tpl-" + tpl + "-" + (System.currentTimeMillis() % 100000)
                                        com.openminis.app.miniapp.platform.MiniAppTemplates
                                            .scaffold(context, id, title, template = tpl)
                                        id
                                    }
                                }.onSuccess { id ->
                                    busy = false
                                    onCreated(id)
                                }.onFailure { e ->
                                    busy = false
                                    error = e.message ?: "Şablon kurulamadı"
                                }
                            }
                        },
                    ) { Text(labels[tpl] ?: tpl) }
                }
                error?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = { if (!busy) onDismiss() }) { Text(stringResource(R.string.miniapp_cancel)) }
        },
    )
}
