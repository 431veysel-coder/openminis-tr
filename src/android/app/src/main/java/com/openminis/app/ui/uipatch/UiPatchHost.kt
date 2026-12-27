package com.openminis.app.ui.uipatch

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.service.OverlayComposeBus
import com.openminis.app.uipatch.UiPatch
import com.openminis.app.uipatch.UiPatchStore
import com.openminis.app.ui.theme.m3Icon

/**
 * [T-runtime-ui-patch] Ekranlara derlemesiz eklenen düğmeler/şeritler.
 *
 * [screen] "chat" ya da "git" olur; [sessionId] "prompt" eylemi için hedef
 * oturumdur (git panelinde de bilinen oturum). [UiPatchStore.patches] akışı
 * toplandığı için ajan yamayı yazdığı anda ekran kendiliğinden yenilenir.
 */
@Composable
internal fun UiPatchRow(
    screen: String,
    sessionId: String?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    LaunchedEffect(screen) { UiPatchStore.ensureLoaded(context) }
    val all by UiPatchStore.patches.collectAsStateWithLifecycle()
    val items = remember(all, screen) {
        all.filter { it.enabled && (it.screen == screen || it.screen == "*") }.sortedBy { it.order }
    }
    if (items.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items.forEach { p ->
            if (p.kind == "banner") {
                Text(
                    text = p.label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            } else {
                val icon: ImageVector = iconFor(p.icon)
                TextButton(
                    onClick = { runPatchAction(context, p, sessionId) },
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(m3Icon(icon), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(text = p.label, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

private fun iconFor(key: String): ImageVector = when (key) {
    "bolt" -> Icons.Filled.Bolt
    "star" -> Icons.Filled.Star
    "code" -> Icons.Filled.Code
    "bug" -> Icons.Filled.BugReport
    "play" -> Icons.Filled.PlayArrow
    "flag" -> Icons.Filled.Flag
    "light" -> Icons.Filled.Lightbulb
    "book" -> Icons.AutoMirrored.Filled.MenuBook
    "chat" -> Icons.Filled.Chat
    "check" -> Icons.Filled.Check
    else -> Icons.Filled.AutoAwesome
}

private fun runPatchAction(context: Context, p: UiPatch, sessionId: String?) {
    when (p.action) {
        "prompt" -> {
            val sid = sessionId
            if (!sid.isNullOrBlank()) {
                OverlayComposeBus.submit(sid, p.value)
                openRoute(context, com.openminis.app.navigation.Routes.chat(sid))
            }
        }
        "route" -> openRoute(context, p.value)
        "url" -> runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.value)))
        }
    }
}

internal fun openRoute(context: Context, route: String) {
    runCatching {
        val uri = Uri.parse("minis://route/" + Uri.encode(route))
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        context.startActivity(intent)
    }
}
