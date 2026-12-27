package com.openminis.app.ui.chat

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.navigation.Routes
import com.openminis.app.ui.canvas.CanvasLaunchBus
import com.openminis.app.ui.uipatch.UiPatchRow
import com.openminis.app.ui.theme.m3Icon

/**
 * [T-chat-quick-access] Sohbet penceresinden sık kullanılan bölümlere kısayol.
 *
 * Ayarlar'a girmeden: Tuval (Canlı Tuval), Ekip (Ekip Çalışma Alanı), Git,
 * Dosyalar, Terminal ve "Daha fazla" (Bellek, Beceriler, MCP, Zamanlanmış
 * görevler, Depolama, Model grupları, Multi-agent, Ayarlar).
 *
 * Tuval doğrudan [CanvasLaunchBus] ile açılır; diğerleri `minis://route/<route>`
 * derin bağlantısıyla gider: MainActivity `launchMode="singleTask"` +
 * `onNewIntent` olduğundan aynı Activity'de işlenir ve NavHost ilgili rotaya
 * atlar — ChatScreen/ChatSplitScaffold'a parametre eklemek gerekmez.
 */
@Composable
internal fun ChatQuickAccessBar(sessionId: String) {
    val context = LocalContext.current
    var showMore by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .padding(start = 8.dp, bottom = 4.dp)
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        QuickChip(Icons.Default.Brush, stringResource(R.string.canvas_open)) {
            CanvasLaunchBus.open(sessionId)
        }
        QuickChip(Icons.Default.Groups, stringResource(R.string.fleet_title)) {
            openRoute(context, Routes.FLEET)
        }
        QuickChip(Icons.AutoMirrored.Filled.Assignment, stringResource(R.string.git_panel_title)) {
            openRoute(context, Routes.gitPanel(sessionId))
        }
        QuickChip(Icons.Default.Folder, stringResource(R.string.chat_menu_browse_chat_files)) {
            openRoute(context, Routes.chatFiles(sessionId))
        }
        QuickChip(Icons.Default.Terminal, stringResource(R.string.chat_menu_open_terminal)) {
            openRoute(context, Routes.terminal(sessionId = sessionId))
        }
        QuickChip(Icons.Default.MoreHoriz, stringResource(R.string.chat_quick_more)) {
            showMore = true
        }
    }
    UiPatchRow(screen = "chat", sessionId = sessionId)

    if (showMore) {
        AlertDialog(
            onDismissRequest = { showMore = false },
            title = { Text(stringResource(R.string.chat_quick_more_title)) },
            text = {
                Column {
                    QuickRow(context, R.string.settings_memory, Routes.MEMORY) { showMore = false }
                    QuickRow(context, R.string.settings_skills, Routes.SKILLS) { showMore = false }
                    QuickRow(context, R.string.settings_mcp, Routes.MCP) { showMore = false }
                    QuickRow(context, R.string.card_title_scheduled_tasks, Routes.SCHEDULED_TASKS) { showMore = false }
                    QuickRow(context, R.string.storage_title, Routes.STORAGE) { showMore = false }
                    QuickRow(context, R.string.settings_model_groups, Routes.MODEL_GROUPS) { showMore = false }
                    QuickRow(context, R.string.settings_multi_agent, Routes.MULTI_AGENT) { showMore = false }
                    QuickRow(context, R.string.settings_title, Routes.SETTINGS) { showMore = false }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMore = false }) {
                    Text(stringResource(R.string.fleet_close))
                }
            },
        )
    }
}

@Composable
private fun QuickChip(icon: ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, shape = RoundedCornerShape(12.dp)) {
        Icon(m3Icon(icon), contentDescription = null, modifier = Modifier.size(18.dp))
        Text(text = label, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun QuickRow(context: Context, labelRes: Int, route: String, onPick: () -> Unit) {
    val label = stringResource(labelRes)
    TextButton(
        onClick = {
            openRoute(context, route)
            onPick()
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(text = label)
    }
}

private fun openRoute(context: Context, route: String) {
    runCatching {
        val uri = Uri.parse("minis://route/" + Uri.encode(route))
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        context.startActivity(intent)
    }
}
