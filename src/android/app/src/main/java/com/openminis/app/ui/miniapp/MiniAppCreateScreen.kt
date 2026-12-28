package com.openminis.app.ui.miniapp

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.miniapp.platform.MiniAppTemplates
import com.openminis.app.miniapp.platform.MiniAppTestRunner
import com.openminis.app.ui.theme.m3Icon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [T-miniapp-platform] "Uygulama üret" ekranı — `miniapp create`'in arayüz karşılığı.
 *
 * Ad + şablon (layout/web) + ağ izni seçilir; şablon kurulur, otomatik test
 * koşar ve sonuç gösterilir. Ajan yolundan (`miniapp_platform create`) farkı
 * yoktur: aynı [MiniAppTemplates] + [MiniAppPlatformStore] kullanılır.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniAppCreateScreen(onBack: () -> Unit, onOpenApp: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var id by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var template by remember { mutableStateOf("layout") }
    var net by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var createdId by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun slug(raw: String): String = raw.lowercase()
        .replace('ı', 'i').replace('İ', 'i').replace('ş', 's').replace('ğ', 'g').replace('ü', 'u')
        .replace('ö', 'o').replace('ç', 'c')
        .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40)
        .let { if (it.isEmpty() || !it[0].isLetterOrDigit()) "app-$it" else it }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.miniapp_create_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(m3Icon(Icons.AutoMirrored.Filled.ArrowBack), contentDescription = "Geri")
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; if (id.isBlank()) id = slug(it) },
                label = { Text("Uygulama adı") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = id,
                onValueChange = { id = slug(it) },
                label = { Text("Kimlik (küçük harf, rakam, tire)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = desc,
                onValueChange = { desc = it },
                label = { Text("Açıklama") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Arayüz:", style = MaterialTheme.typography.bodyMedium)
                FilterChip(selected = template == "layout", onClick = { template = "layout" }, label = { Text("JSON layout") })
                FilterChip(selected = template == "web", onClick = { template = "web" }, label = { Text("Web (HTML)") })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Ağ izni (net.http)", Modifier.weight(1f))
                Switch(checked = net, onCheckedChange = { net = it })
            }
            Button(
                enabled = name.isNotBlank() && id.isNotBlank() && !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        val perms = buildList {
                            add("storage"); add("ui.layout"); if (net) add("net.http")
                        }
                        val outcome = withContext(Dispatchers.IO) {
                            runCatching {
                                val rec = MiniAppTemplates.build(id, name, desc, template, perms)
                                val errs = rec.manifest.validate()
                                if (errs.isNotEmpty()) return@runCatching "Manifest geçersiz: " + errs.joinToString("; ")
                                MiniAppTemplates.scaffold(context, id, name, desc, template, perms)
                                val rep = MiniAppTestRunner.run(context, id)
                                if (rep.ok) "Üretildi ve testler geçti (${rep.results.size}/${rep.results.size})." else "Üretildi; test: ${rep.summary()}"
                            }.getOrElse { "Üretilemedi: ${it.message}" }
                        }
                        busy = false
                        result = outcome
                        if (outcome.startsWith("Üretildi")) {
                            createdId = id
                            Toast.makeText(context, "$name hazır", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
            ) { Text(if (busy) "Üretiliyor…" else "Üret") }
            result?.let { r ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(r, style = MaterialTheme.typography.bodySmall)
                        createdId?.let { cid ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onOpenApp(cid) }) { Text("Aç") }
                                OutlinedButton(onClick = { onBack() }) { Text("Kapat") }
                            }
                        }
                    }
                }
            }
            Text(
                "İpucu: Ajan `miniapp_platform` aracıyla daha karmaşık uygulamalar da yazabilir. Şablon: sayaç iskeleti (main.js).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
