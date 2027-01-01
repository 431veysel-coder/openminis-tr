package com.openminis.app.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.R
import com.openminis.app.accessibility.MinisAccessibilityService
import com.openminis.app.offload.ShizukuManager
import com.openminis.app.power.PowerOptimizationManager
import com.openminis.app.screenuse.LiveScreenConfig
import com.openminis.app.screenuse.LiveScreenMetrics
import com.openminis.app.screenuse.LiveScreenSession
import com.openminis.app.screenuse.ScreenUsePrefs
import com.openminis.app.screenuse.live.LiveInterventionEngine
import com.openminis.app.ui.uipatch.UiPatchRow
import com.openminis.app.screenuse.live.LiveInterventionPrefs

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
    // [T-live-intervention-enabled] v2 anahtarı: tercihi yaz + motoru başlat; hata varsa geri al.
    fun startV2(onError: (String) -> Unit, onPreferred: (Boolean) -> Unit) {
        LiveInterventionPrefs.setEnabled(context, true)
        onPreferred(true)
        val out = LiveInterventionEngine.start(context)
        if (!out.ok) {
            LiveInterventionPrefs.setEnabled(context, false)
            onPreferred(false)
            onError(out.message)
        }
    }
    val ready = remember(tick) { buildReadiness(context) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.readiness_section_title),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 6.dp),
        )
        val readyCount = ready.count { it.ok }
        Text(
            text = stringResource(R.string.readiness_summary, readyCount, ready.size),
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
                        text = stringResource(R.string.readiness_fix_action),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }

        Spacer(Modifier.size(12.dp))
        Text(
            text = stringResource(R.string.live_screen_section_title),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 6.dp),
        )
        // [T-live-screen-session-persist] Süreç yeniden başladıysa oturumu geri yükle.
        var liveOn by remember {
            LiveScreenSession.ensureRestored(context)
            mutableStateOf(LiveScreenSession.userEnabled(context))
        }
        var showConsent by remember { mutableStateOf(false) }
        val liveActive = remember(tick, liveOn) { LiveScreenSession.isActive() }
        ReadinessToggleRow(
            title = stringResource(R.string.live_screen_toggle_title),
            detail = when {
                liveActive -> stringResource(R.string.live_screen_toggle_detail_active, LiveScreenSession.remainingSec())
                liveOn -> stringResource(R.string.live_screen_toggle_detail_ready)
                else -> stringResource(R.string.live_screen_toggle_detail_off)
            },
            checked = liveOn,
            onCheckedChange = { want ->
                // [T-live-screen-consent] İlk açılışta ekranın modele gönderileceğini bir kez onaylat.
                if (want && !LiveScreenSession.hasConsent(context)) {
                    showConsent = true
                } else {
                    liveOn = want
                    LiveScreenSession.setUserEnabled(context, want)
                    tick++
                }
            },
        )
        if (showConsent) {
            AlertDialog(
                onDismissRequest = { showConsent = false },
                title = { Text(stringResource(R.string.live_screen_consent_title)) },
                text = { Text(stringResource(R.string.live_screen_consent_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        showConsent = false
                        LiveScreenSession.grantConsent(context)
                        liveOn = true
                        LiveScreenSession.setUserEnabled(context, true)
                        tick++
                    }) { Text(stringResource(R.string.live_screen_consent_allow)) }
                },
                dismissButton = {
                    TextButton(onClick = { showConsent = false }) {
                        Text(stringResource(R.string.live_screen_consent_cancel))
                    }
                },
            )
        }

        // [T-live-screen-ttl-ui] Oturum süresi seçenekleri (60/120/300/600/900 sn).
        var liveTtl by remember { mutableStateOf(LiveScreenSession.ttlSec(context)) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                text = stringResource(R.string.live_screen_ttl_title),
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.live_screen_ttl_detail, liveTtl),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp),
            ) {
                LiveScreenSession.TTL_PRESETS.forEach { sec ->
                    FilterChip(
                        selected = liveTtl == sec,
                        onClick = {
                            liveTtl = sec
                            LiveScreenSession.setTtlSec(context, sec)
                            // Açık oturum varsa yeni süreyle uzanır.
                            if (LiveScreenSession.isActive()) LiveScreenSession.extend(context, sec)
                            tick++
                        },
                        label = {
                            Text(
                                text = if (sec >= 60) "${sec / 60} dk" else "$sec sn",
                                fontSize = 12.sp,
                            )
                        },
                        modifier = Modifier.padding(end = 6.dp),
                    )
                }
            }
        }

        // [T-canli-ekran-05-arayuz] model seçici (tüm sağlayıcılar) + ses + akış + sanal ekran arka plan
        LiveScreenAdvancedSection(context) { tick++ }

        // [T-live-screen-audit-view] Son oturum olayları — "ne zaman kim açtı/kapattı".
        val recent = remember(tick) { LiveScreenMetrics.recentAudit(context, 5) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                text = stringResource(R.string.live_screen_recent_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (recent.isEmpty()) {
                Text(
                    text = stringResource(R.string.live_screen_recent_empty),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                recent.forEach { line ->
                    Text(
                        text = line.take(140),
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        var pauseOff by remember { mutableStateOf(ScreenUsePrefs.pauseOnScreenOff(context)) }
        ReadinessToggleRow(
            title = stringResource(R.string.live_screen_pause_off_title),
            detail = stringResource(R.string.live_screen_pause_off_detail),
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
                    text = stringResource(R.string.live_screen_profile_title),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(
                        R.string.live_screen_profile_detail,
                        liveCfg.profile,
                        liveCfg.maxSize,
                        (liveCfg.scale() * 100).toInt(),
                    ),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = stringResource(R.string.live_screen_change),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        // [T-live-screen-honest-ui] Tek kare çekim yalnız `scale` (max_size) kullanır;
        // fps/bitrate/codec şu an tek-kare yolunda etkisiz — yanıltıcı "30 FPS" satırı
        // yerine bunu açıkça söyle.
        Text(
            text = stringResource(R.string.live_screen_profile_note),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp),
        )

        // [T-live-intervention-v2] Canlı müdahale: gerçek zamanlı ekran + ses oturumu (Gemini Live).
        Spacer(Modifier.size(12.dp))
        Text(
            text = stringResource(R.string.live_v2_section_title),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 6.dp),
        )
        var v2Preferred by remember { mutableStateOf(LiveInterventionPrefs.enabled(context)) }
        var v2Error by remember { mutableStateOf<String?>(null) }
        var showV2Consent by remember { mutableStateOf(false) }
        val v2Status by LiveInterventionEngine.status.collectAsStateWithLifecycle()
        val v2Running = v2Status.phase.name != "IDLE" && v2Status.phase.name != "STOPPED"
        ReadinessToggleRow(
            title = stringResource(R.string.live_v2_toggle_title),
            detail = when {
                v2Running && v2Status.voiceInput ->
                    stringResource(R.string.live_v2_toggle_detail_running, v2Status.phase.name, v2Status.framesSent.toLong())
                v2Running ->
                    stringResource(R.string.live_v2_toggle_detail_running_observer, v2Status.phase.name, v2Status.framesSent.toLong())
                v2Error != null -> stringResource(R.string.live_v2_toggle_detail_start_failed, v2Error!!)
                v2Preferred -> stringResource(R.string.live_v2_toggle_detail_ready)
                else -> stringResource(R.string.live_v2_toggle_detail_off)
            },
            checked = v2Running || v2Preferred,
            onCheckedChange = { on ->
                // [T-live-intervention-enabled] Anahtar artık gerçekten iş yapar:
                // aç → tercih kaydedilir + oturum başlatılır; kapat → oturum durur.
                // [T-live-screen-consent] Onay yoksa önce onay diyaloğu.
                v2Error = null
                if (on) {
                    if (!LiveScreenSession.hasConsent(context)) {
                        showV2Consent = true
                    } else {
                        startV2(onError = { e -> v2Error = e }, onPreferred = { v2Preferred = it })
                    }
                } else {
                    LiveInterventionEngine.stop()
                    LiveInterventionPrefs.setEnabled(context, false)
                    v2Preferred = false
                }
            },
        )
        if (showV2Consent) {
            AlertDialog(
                onDismissRequest = { showV2Consent = false },
                title = { Text(stringResource(R.string.live_screen_consent_title)) },
                text = { Text(stringResource(R.string.live_screen_consent_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        showV2Consent = false
                        LiveScreenSession.grantConsent(context)
                        startV2(onError = { e -> v2Error = e }, onPreferred = { v2Preferred = it })
                    }) { Text(stringResource(R.string.live_screen_consent_allow)) }
                },
                dismissButton = {
                    TextButton(onClick = { showV2Consent = false }) {
                        Text(stringResource(R.string.live_screen_consent_cancel))
                    }
                },
            )
        }
        Text(
            text = stringResource(R.string.live_v2_note),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp),
        )
        UiPatchRow(screen = "settings", sessionId = null)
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
        title = context.getString(R.string.readiness_battery_title),
        detail = if (batteryOk) context.getString(R.string.readiness_battery_ok) else context.getString(R.string.readiness_battery_missing),
        ok = batteryOk,
        onFix = { openIntent(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
    )

    // 2) Bildirim izni
    val notifOk = runCatching {
        androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
    }.getOrDefault(false)
    items += ReadinessItem(
        title = context.getString(R.string.readiness_notifications_title),
        detail = if (notifOk) context.getString(R.string.readiness_notifications_ok) else context.getString(R.string.readiness_notifications_missing),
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
        title = context.getString(R.string.readiness_alarm_title),
        detail = if (alarmOk) context.getString(R.string.readiness_alarm_ok) else context.getString(R.string.readiness_alarm_missing),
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
        title = context.getString(R.string.readiness_overlay_title),
        detail = if (overlayOk) context.getString(R.string.readiness_overlay_ok) else context.getString(R.string.readiness_overlay_missing),
        ok = overlayOk,
        onFix = { openIntent(context, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri)) },
    )

    // 5) Erişilebilirlik servisi
    val a11yOk = MinisAccessibilityService.getInstance() != null
    items += ReadinessItem(
        title = context.getString(R.string.readiness_a11y_title),
        detail = if (a11yOk) context.getString(R.string.readiness_a11y_ok) else context.getString(R.string.readiness_a11y_missing),
        ok = a11yOk,
        onFix = { openIntent(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
    )

    // 6) Shizuku
    val shizukuOk = runCatching { ShizukuManager.isReady() }.getOrDefault(false)
    items += ReadinessItem(
        title = context.getString(R.string.readiness_shizuku_title),
        detail = if (shizukuOk) context.getString(R.string.readiness_shizuku_ok) else context.getString(R.string.readiness_shizuku_missing),
        ok = shizukuOk,
        onFix = {
            openIntent(context, Intent("moe.shizuku.manager.action.START_MAIN").setPackage("moe.shizuku.manager"))
        },
    )

    // 7) Ekran açık mı (bilgi)
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val interactive = pm?.isInteractive == true
    items += ReadinessItem(
        title = context.getString(R.string.readiness_screen_title),
        detail = if (interactive) context.getString(R.string.readiness_screen_ok) else context.getString(R.string.readiness_screen_off),
        ok = interactive,
        onFix = null,
    )
    return items
}
