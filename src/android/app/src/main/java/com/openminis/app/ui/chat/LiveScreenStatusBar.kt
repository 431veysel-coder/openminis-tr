package com.openminis.app.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.R
import com.openminis.app.screenuse.LiveScreenSession
import com.openminis.app.screenuse.live.LiveInterventionEngine
import com.openminis.app.screenuse.live.LiveInterventionPrefs
import com.openminis.app.ui.theme.m3Icon
import kotlinx.coroutines.delay

/**
 * [T-live-screen-statusbar] Kompozörün üstünde canlı ekran/müdahale şeridi.
 *
 * Tasarım hedefi: kullanıcı "şu an ekranım paylaşılıyor mu?" sorusunun cevabını
 * sohbette tek bakışta görsün ve tek dokunuşla yönetebilsin:
 *  - Canlı ekran oturumu açıkken: kalan süre sayacı + "Uzat" (TTL'i yeniden doldur)
 *    + "Durdur" (oturumu ve kullanıcı anahtarını kapat).
 *  - Canlı müdahale çalışırken: model + aşama + sesli/gözlemci durumu + "Durdur".
 * Hiçbiri açık değilken hiçbir şey çizmez (sıfır yer kaplar).
 */
@Composable
internal fun LiveScreenStatusBar(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val liveState by LiveScreenSession.state.collectAsStateWithLifecycle()
    val intervention by LiveInterventionEngine.status.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val liveActive = liveState.active && liveState.untilMs > now
    val v2Running = intervention.phase.name != "IDLE" && intervention.phase.name != "STOPPED"

    LaunchedEffect(liveActive, v2Running) {
        while (liveActive || v2Running) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    if (!liveActive && !v2Running) return

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)) {
            if (v2Running) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(
                        imageVector = m3Icon(Icons.Default.Mic),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.live_bar_intervention_title),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        val detail = if (intervention.voiceInput) {
                            stringResource(
                                R.string.live_bar_intervention_detail,
                                intervention.model.ifBlank { "?" },
                                intervention.phase.name,
                            )
                        } else {
                            stringResource(
                                R.string.live_bar_intervention_detail_observer,
                                intervention.model.ifBlank { "?" },
                                intervention.phase.name,
                            )
                        }
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        // [T-canli-ekran-05-arayuz] hat etiketi + gönderilen kare
                        val frames = com.openminis.app.screenuse.LiveScreenMetrics.streamJson()
                            .optInt("frames", 0)
                        val laneLabel = when (intervention.lane) {
                            com.openminis.app.screenuse.live.LiveLane.NATIVE_REALTIME -> "gerçek zamanlı"
                            com.openminis.app.screenuse.live.LiveLane.PIPELINE -> "sesli+ekran hattı"
                            else -> "sıralı döngü"
                        }
                        Text(
                            text = "$laneLabel · $frames kare" +
                                (intervention.lastError?.let { " · $it" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = {
                        LiveInterventionEngine.stop()
                        LiveInterventionPrefs.setEnabled(context, false)
                    }) { Text(stringResource(R.string.live_bar_stop)) }
                }
            }
            if (liveActive) {
                val leftSec = ((liveState.untilMs - now) / 1000L).coerceAtLeast(0L).toInt()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(
                        imageVector = m3Icon(Icons.Default.Visibility),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.live_bar_screen_title),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        val byText = if (liveState.by == "ai") stringResource(R.string.live_bar_by_ai)
                            else stringResource(R.string.live_bar_by_user)
                        Text(
                            text = stringResource(R.string.live_bar_screen_detail, leftSec, byText),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { LiveScreenSession.extend(context) }) {
                        Text(stringResource(R.string.live_bar_extend))
                    }
                    TextButton(onClick = {
                        LiveScreenSession.stop(context)
                        LiveScreenSession.setUserEnabled(context, false)
                    }) { Text(stringResource(R.string.live_bar_stop)) }
                }
            }
        }
    }
}
