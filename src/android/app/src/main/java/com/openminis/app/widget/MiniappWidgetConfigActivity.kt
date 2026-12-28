package com.openminis.app.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.openminis.app.miniapp.platform.MiniAppPlatformStore

/**
 * [T-miniapp-platform] Ana ekran MiniApp widget'ı konfigüratörü.
 *
 * Widget başına hangi MiniApp'in `widget.set` metnini göstereceğini seçer
 * ("En son gönderen" varsayılanı da seçilebilir). Seçim
 * [MiniappWidgetProvider.bind] ile widget kimliğine kaydedilir.
 */
class MiniappWidgetConfigActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        setContent {
            MaterialTheme {
                Surface {
                    val apps = remember { MiniAppPlatformStore.all(applicationContext) }
                    var selected by remember { mutableStateOf(MiniappWidgetProvider.boundApp(applicationContext, widgetId) ?: "") }
                    Column(Modifier.padding(16.dp)) {
                        Text("Widget hangi MiniApp'i göstersin?", style = MaterialTheme.typography.titleMedium)
                        LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            item {
                                Row(
                                    Modifier.fillMaxWidth().clickable { selected = "" }.padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(selected = selected.isEmpty(), onClick = { selected = "" })
                                    Text("En son gönderen (otomatik)")
                                }
                            }
                            items(apps, key = { it.manifest.id }) { rec ->
                                Row(
                                    Modifier.fillMaxWidth().clickable { selected = rec.manifest.id }.padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(selected = selected == rec.manifest.id, onClick = { selected = rec.manifest.id })
                                    Text("${rec.manifest.name} (${rec.manifest.id})")
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                            androidx.compose.material3.Button(
                                onClick = {
                                    MiniappWidgetProvider.bind(applicationContext, widgetId, selected.ifBlank { null })
                                    setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
                                    finish()
                                },
                            ) { Text("Kaydet") }
                            androidx.compose.material3.TextButton(
                                onClick = { finish() },
                                modifier = Modifier.padding(start = 8.dp),
                            ) { Text("Vazgeç") }
                        }
                    }
                }
            }
        }
    }
}
