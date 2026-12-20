package com.openminis.app.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.foundation.background
import com.openminis.app.accessibility.MinisAccessibilityService
import com.openminis.app.offload.ShizukuManager
import com.openminis.app.power.PowerOptimizationManager
import com.openminis.app.screenuse.LiveScreenConfig
import com.openminis.app.screenuse.LiveScreenSession
import com.openminis.app.screenuse.ScreenUsePrefs

/**
 * [T-daima-hazir] "Daima Hazır" kontrol listesi + canlı ekran tercihleri.
 *
 * Hibrit çalışma (ön/arka plan, ekran açık/kapalı) için gereken izin ve
 * yetenekleri tek yerde "hazır / eksik" olarak gösterir; satıra dokununca
 * ilgili sistem ayarını açar. Ayrıca canlı ekran oturumunun kullanıcı
 * anahtarı ve "ekran kapalıyken duraklat" tercihi buradadır.
 */
@Composable
internal fun ReadinessSection() {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val ready = remember(tick) { buildReadiness(context) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "DAİMA HAZIR",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 6.dp),
        )
        val readyCount = ready.count { it.ok }
        Text(
            text = "Hazır: $readyCount / ${ready.size} — hibrit çalışma ve ekran kullanımı için",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
        )
        ready.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable {
                        runCatching { item.onFix?.invoke() }
                        tick++
                    }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (item.ok) "✓" else "✗",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (item.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = item.detail,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!item.ok && item.onFix != null) {
                    Text(
                        text = "Aç",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }

        Spacer(Modifier.size(12.dp))
        Text(
            text = "CANLI EKRAN (İSTEK ÜZERİNE)",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 6.dp),
        )
        var liveOn by remember { mutableStateOf(LiveScreenSession.userEnabled(context)) }
        ReadinessToggleRow(
            title = "Canlı ekran okuma",
            detail = if (LiveScreenSession.isActive()) {
                "Oturum açık — kalan ${LiveScreenSession.remainingSec()} sn"
            } else {
                "Kapalı. Açınca ajan ekranı görebilir; süre dolunca kendiliğinden kapanır."
            },
            checked = liveOn,
            onCheckedChange = {
                liveOn = it
                LiveScreenSession.setUserEnabled(context, it)
            },
        )
        var pauseOff by remember { mutableStateOf(ScreenUsePrefs.pauseOnScreenOff(context)) }
        ReadinessToggleRow(
            title = "Ekran kapalıyken duraklat",
            detail = "Ekran kapanınca ajan ekrana dokunmayı bırakır (pil dostu).",
            checked = pauseOff,
            onCheckedChange = {
                pauseOff = it
                ScreenUsePrefs.setPauseOnScreenOff(context, it)
            },
        )
        // [T-live-screen-perf] Akış profili: pil dostu (15 FPS/720p/4M) · dengeli (30/1280/8M) · kalite (60/1080p/12M)
        var liveCfg by remember { mutableStateOf(LiveScreenConfig.load(context)) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable {
                    val order = listOf("battery", "balanced", "quality")
                    val next = order[(order.indexOf(liveCfg.profile).coerceAtLeast(0) + 1) % order.size]
                    liveCfg = LiveScreenConfig.applyProfile(context, next)
                }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Canlı ekran akış profili",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${liveCfg.profile} · ${liveCfg.fps} FPS · ${liveCfg.maxSize} · ${liveCfg.bitrateMbps} Mbps · ${liveCfg.codec.uppercase()}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "Değiştir",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun ReadinessToggleRow(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
            Text(text = detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private data class ReadinessItem(
    val title: String,
    val detail: String,
    val ok: Boolean,
    val onFix: (() -> Unit)? = null,
)

private fun openIntent(context: Context, intent: Intent) {
    runCatching {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun buildReadiness(context: Context): List<ReadinessItem> {
    val items = ArrayList<ReadinessItem>()
    val pkgUri = Uri.parse("package:${context.packageName}")

    // 1) Pil optimizasyonu muafiyeti
    val batteryOk = PowerOptimizationManager.isIgnoringBatteryOptimizations(context)
    items += ReadinessItem(
        title = "Pil optimizasyonu muafiyeti",
        detail = if (batteryOk) "Uygulama pil optimizasyonundan muaf." else "Arka planda kesinti olmaması için muafiyet gerekli.",
        ok = batteryOk,
        onFix = { openIntent(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
    )

    // 2) Bildirim izni
    val notifOk = runCatching {
        androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
    }.getOrDefault(false)
    items += ReadinessItem(
        title = "Bildirimler",
        detail = if (notifOk) "Bildirimler açık." else "Ön plan servisi durumunu görmek için bildirim gerekli.",
        ok = notifOk,
        onFix = {
            openIntent(
                context,
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
        },
    )

    // 3) Tam alarm izni (Android 12+)
    val alarmOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching {
            (context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager).canScheduleExactAlarms()
        }.getOrDefault(false)
    } else true
    items += ReadinessItem(
        title = "Tam alarm (zamanlanmış görevler)",
        detail = if (alarmOk) "Zamanlanmış görevler tam saatte çalışabilir." else "Tam alarm izni kapalı — zamanlanmış görevler gecikebilir.",
        ok = alarmOk,
        onFix = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                openIntent(context, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkgUri))
            }
        },
    )

    // 4) Overlay izni
    val overlayOk = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
    items += ReadinessItem(
        title = "Diğer uygulamaların üzerinde göster",
        detail = if (overlayOk) "Ekran kullanımı rozeti ve fare imleci açılabilir." else "Rozet/fare/ekran kullanımı göstergesi için gerekli.",
        ok = overlayOk,
        onFix = { openIntent(context, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri)) },
    )

    // 5) Erişilebilirlik servisi
    val a11yOk = MinisAccessibilityService.getInstance() != null
    items += ReadinessItem(
        title = "Erişilebilirlik servisi",
        detail = if (a11yOk) "Ekran okuma / dokunma etkin." else "Ekranı okumak ve dokunmak için etkinleştir.",
        ok = a11yOk,
        onFix = { openIntent(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
    )

    // 6) Shizuku
    val shizukuOk = runCatching { ShizukuManager.isReady() }.getOrDefault(false)
    items += ReadinessItem(
        title = "Shizuku",
        detail = if (shizukuOk) "Shizuku hazır — sanal ekran/gizli API'ler kullanılabilir." else "Sanal ekran / gizli API'ler için Shizuku çalışır değil.",
        ok = shizukuOk,
        onFix = {
            openIntent(context, Intent("moe.shizuku.manager.action.START_MAIN").setPackage("moe.shizuku.manager"))
        },
    )

    // 7) Ekran açık mı (bilgi)
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val interactive = pm?.isInteractive == true
    items += ReadinessItem(
        title = "Ekran durumu",
        detail = if (interactive) "Ekran açık." else "Ekran kapalı.",
        ok = interactive,
        onFix = null,
    )
    return items
}
