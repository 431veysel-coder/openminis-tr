package com.openminis.app.ui.uipatch

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.service.OverlayComposeBus
import com.openminis.app.uipatch.UiPatch
import com.openminis.app.uipatch.UiPatchStore
import com.openminis.app.ui.theme.m3Icon

/**
 * [T-runtime-ui-patch] Ekranlara derlemesiz eklenen düğmeler/şeritler/kartlar.
 *
 * [screen] "chat" | "git" | "settings" | "team" olur; [sessionId] "prompt"
 * eylemi için hedef oturumdur. [UiPatchStore] akışları toplandığı için ajan
 * yamayı yazdığı anda ekran kendiliğinden yenilenir. Her bileşen **uzun basınca**
 * kullanıcı onayıyla kaldırılır ("bu butonu istemiyorum" → dokun-uzun bas).
 */
@Composable
internal fun UiPatchRow(
    screen: String,
    sessionId: String?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    LaunchedEffect(screen) {
        UiPatchStore.ensureLoaded(context)
        UiPatchStore.refreshIfChanged(context)
    }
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
        items.forEach { p -> UiPatchItem(context, p, sessionId) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UiPatchItem(context: Context, p: UiPatch, sessionId: String?) {
    val accent = patchColor(p.color)
    when (p.kind) {
        "banner" -> Text(
            text = p.label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (accent == null) MaterialTheme.colorScheme.onSurfaceVariant else accent,
            modifier = Modifier
                .combinedClickable(onClick = { if (p.action != "none") runPatchAction(context, p, sessionId) },
                    onLongClick = { UiPatchStore.remove(context, p.id) })
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        "note" -> Surface(
            shape = RoundedCornerShape(10.dp),
            color = (accent ?: MaterialTheme.colorScheme.primary).copy(alpha = 0.10f),
            modifier = Modifier.combinedClickable(
                onClick = { if (p.action != "none") runPatchAction(context, p, sessionId) },
                onLongClick = { UiPatchStore.remove(context, p.id) },
            ),
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                Text(p.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (p.body.isNotBlank()) {
                    Text(
                        p.body,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                    )
                }
            }
        }
        "section" -> Column(
            Modifier
                .combinedClickable(onClick = {}, onLongClick = { UiPatchStore.remove(context, p.id) })
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(p.label, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            if (p.body.isNotBlank()) {
                Text(p.body, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // [T-ui-patch-icon-catalog] tek başına büyük simge düğmesi (etiket = alt yazı)
        "icon" -> Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .combinedClickable(
                    onClick = { if (p.action != "none") runPatchAction(context, p, sessionId) },
                    onLongClick = { UiPatchStore.remove(context, p.id) },
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            androidx.compose.material3.Icon(
                m3Icon(iconFor(p.icon)),
                contentDescription = p.label,
                modifier = Modifier.size(26.dp),
                tint = accent ?: MaterialTheme.colorScheme.primary,
            )
            if (p.label.isNotBlank()) {
                Text(
                    text = p.label,
                    fontSize = 10.sp,
                    color = accent ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        // [T-ui-patch-icon-catalog] yatay ayraç
        "divider" -> androidx.compose.material3.HorizontalDivider(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .combinedClickable(onClick = {}, onLongClick = { UiPatchStore.remove(context, p.id) }),
            color = accent ?: MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
        else -> Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color.Transparent,
            modifier = Modifier.combinedClickable(
                onClick = { runPatchAction(context, p, sessionId) },
                onLongClick = { UiPatchStore.remove(context, p.id) },
            ),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                val icon: ImageVector = iconFor(p.icon)
                androidx.compose.material3.Icon(
                    m3Icon(icon), contentDescription = null, modifier = Modifier.size(18.dp),
                    tint = accent ?: MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = p.label,
                    modifier = Modifier.padding(start = 6.dp),
                    fontSize = 13.sp,
                    color = accent ?: MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

private fun patchColor(name: String): Color? = when (name) {
    "accent" -> Color(0xFF3B82F6)
    "success" -> Color(0xFF22C55E)
    "warn" -> Color(0xFFF59E0B)
    "danger" -> Color(0xFFEF4444)
    else -> null
}

// [T-ui-patch-icon-catalog] 40+ simge: tek kaynak UiPatchIcons kataloğu.
private fun iconFor(key: String): ImageVector =
    com.openminis.app.uipatch.UiPatchIcons.forKey(key)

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
        "copy" -> runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(p.label, p.value))
        }
        // [T-mini-apps] derlemesiz eklenen ikon/simgeyi mini uygulamaya bağlar
        "miniapp" -> com.openminis.app.miniapp.MiniAppRunner.run(context, p.value, sessionId)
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

/**
 * [T-runtime-ui-patch] Metin geçersiz kılma: `ui_patch action=set_text` ile
 * bir dizge kaynağı değiştirildiyse onu, yoksa normal çeviriyi döndürür.
 * Derleme gerekmez — yama veri olarak `patches.json` içinde durur.
 */
@Composable
internal fun uiText(id: Int): String {
    val ctx = LocalContext.current
    val overrides by UiPatchStore.texts.collectAsStateWithLifecycle()
    LaunchedEffect(id) {
        UiPatchStore.ensureLoaded(ctx)
        UiPatchStore.refreshIfChanged(ctx)
    }
    val key = remember(id, ctx) {
        runCatching { ctx.resources.getResourceEntryName(id) }.getOrDefault("")
    }
    val replacement = if (key.isNotEmpty()) overrides[key] else null
    return replacement ?: stringResource(id)
}
