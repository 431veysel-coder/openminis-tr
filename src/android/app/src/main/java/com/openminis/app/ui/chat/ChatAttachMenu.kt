package com.openminis.app.ui.chat

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.R
import com.openminis.app.screenuse.LiveScreenSession
import com.openminis.app.screenuse.live.LiveInterventionEngine
import com.openminis.app.screenuse.live.LiveInterventionPrefs
import com.openminis.app.ui.components.MinisMenuDivider
import com.openminis.app.ui.components.MinisMenuSectionHeader
import com.openminis.app.ui.theme.m3Icon
import com.openminis.app.vscreen.VirtualScreenManager

/**
 * [T-chat-attach-screen] Sohbet penceresindeki "+" menüsü — dosya/kamera öğeleri
 * ve **Ekran** bölümü (Canlı Ekran + Sanal Ekran).
 *
 * Ekran bölümü ekran modlarını Ayarlar'a girmeden, sohbetin kendi "+" menüsünden
 * açıp kapatmayı sağlar:
 *  - **Canlı Ekran**: `LiveScreenSession.setUserEnabled` → TTL'li oturum açar
 *    (ajan ekranı okuyabilir/görebilir); tekrar dokununca kapanır.
 *  - **Sanal Ekran**: ilk dokunuşta `VirtualScreenManager.create` ile ajan
 *    sahipli bir sanal ekran açar (tier ladder: root → Shizuku → in-app);
 *    ikinci dokunuşta açık hepsini kapatır.
 *
 * Menü içeriği `MinisMenu { ... }` gövdesinde çağrılır; `onDismiss` menüyü kapatır.
 */
@Composable
internal fun ChatAttachMenuItems(
    onDismiss: () -> Unit,
    onTakePhoto: () -> Unit,
    onChooseMedia: () -> Unit,
    onAddFile: () -> Unit,
) {
    // iOS parity: Take Photo / Choose Photos & Videos / Add File
    DropdownMenuItem(
        text = { Text(stringResource(R.string.chat_attach_take_photo)) },
        leadingIcon = { Icon(m3Icon(Icons.Default.CameraAlt), contentDescription = null) },
        onClick = {
            onDismiss()
            onTakePhoto()
        },
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.chat_attach_choose_photos_videos)) },
        leadingIcon = { Icon(m3Icon(Icons.Default.PhotoLibrary), contentDescription = null) },
        onClick = {
            onDismiss()
            onChooseMedia()
        },
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.chat_attach_add_file)) },
        leadingIcon = { Icon(m3Icon(Icons.Default.Description), contentDescription = null) },
        onClick = {
            onDismiss()
            onAddFile()
        },
    )
    MinisMenuDivider()
    // [T-chat-attach-screen] Ekran bölümü: Canlı Ekran / Sanal Ekran.
    ChatAttachScreenMenuItems(onDismiss)
}

@Composable
private fun ChatAttachScreenMenuItems(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val liveState = LiveScreenSession.state.collectAsStateWithLifecycle().value
    val liveActive = liveState.active && LiveScreenSession.isActive()
    var virtualCount by remember { mutableIntStateOf(VirtualScreenManager.list().size) }

    MinisMenuSectionHeader(title = stringResource(R.string.chat_attach_screen_section))

    // Canlı Ekran: TTL'li okuma oturumu
    DropdownMenuItem(
        text = {
            Column {
                Text(stringResource(R.string.chat_attach_live_screen))
                Text(
                    text = if (liveActive) {
                        stringResource(R.string.chat_attach_live_screen_on, LiveScreenSession.remainingSec())
                    } else {
                        stringResource(R.string.chat_attach_live_screen_off)
                    },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        leadingIcon = { Icon(m3Icon(Icons.Default.Visibility), contentDescription = null) },
        onClick = {
            onDismiss()
            val msg = if (LiveScreenSession.isActive()) {
                LiveScreenSession.setUserEnabled(context, false)
                context.getString(R.string.chat_attach_live_screen_off)
            } else if (!LiveScreenSession.hasConsent(context)) {
                // [T-live-screen-consent] İlk onay ayarlardaki onay diyaloğundan alınır.
                context.getString(R.string.live_screen_consent_needed)
            } else {
                LiveScreenSession.setUserEnabled(context, true)
                context.getString(
                    R.string.chat_attach_live_screen_on,
                    LiveScreenSession.remainingSec(),
                )
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        },
    )

    // [T-live-intervention-attach] Canlı Müdahale (beta): gerçek zamanlı ekran + mikrofon oturumu.
    // Ayarlar'daki anahtarla aynı motoru kullanır; buradan hızlı aç/kapat.
    val v2Status by LiveInterventionEngine.status.collectAsStateWithLifecycle()
    val v2Running = v2Status.phase.name != "IDLE" && v2Status.phase.name != "STOPPED"
    DropdownMenuItem(
        text = {
            Column {
                Text(stringResource(R.string.chat_attach_live_intervention))
                Text(
                    text = if (v2Running) {
                        if (v2Status.voiceInput) stringResource(R.string.chat_attach_live_intervention_on)
                        else stringResource(R.string.chat_attach_live_intervention_on_observer)
                    } else {
                        stringResource(R.string.chat_attach_live_intervention_off)
                    },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        leadingIcon = { Icon(m3Icon(Icons.Default.Mic), contentDescription = null) },
        onClick = {
            onDismiss()
            val msg = if (v2Running) {
                LiveInterventionEngine.stop()
                LiveInterventionPrefs.setEnabled(context, false)
                context.getString(R.string.chat_attach_live_intervention_stopped)
            } else if (!LiveScreenSession.hasConsent(context)) {
                context.getString(R.string.live_screen_consent_needed)
            } else {
                LiveInterventionPrefs.setEnabled(context, true)
                val out = LiveInterventionEngine.start(context)
                if (out.ok) context.getString(R.string.chat_attach_live_intervention_on)
                else {
                    LiveInterventionPrefs.setEnabled(context, false)
                    out.message
                }
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        },
    )

    // Sanal Ekran: ajan sahipli VirtualDisplay — aç / kapat
    DropdownMenuItem(
        text = {
            Column {
                Text(stringResource(R.string.chat_attach_virtual_screen))
                Text(
                    text = if (virtualCount > 0) {
                        stringResource(R.string.chat_attach_virtual_screen_on, virtualCount)
                    } else {
                        stringResource(R.string.chat_attach_virtual_screen_off)
                    },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        leadingIcon = { Icon(m3Icon(Icons.Default.DesktopWindows), contentDescription = null) },
        onClick = {
            onDismiss()
            val existing = VirtualScreenManager.list()
            val msg: String = if (existing.isEmpty()) {
                val outcome = runCatching {
                    VirtualScreenManager.create(0, 0, 0, null, context)
                }.getOrNull()
                when (outcome) {
                    is VirtualScreenManager.CreateOutcome.Created -> {
                        virtualCount = VirtualScreenManager.list().size
                        context.getString(R.string.chat_attach_virtual_screen_opened, outcome.screen.displayId)
                    }
                    is VirtualScreenManager.CreateOutcome.FactoryMissing ->
                        context.getString(R.string.chat_attach_virtual_screen_fail, outcome.message)
                    is VirtualScreenManager.CreateOutcome.Failed ->
                        context.getString(R.string.chat_attach_virtual_screen_fail, outcome.message)
                    null -> context.getString(R.string.chat_attach_virtual_screen_fail, "error")
                }
            } else {
                for (s in existing) runCatching { VirtualScreenManager.destroy(s.displayId) }
                virtualCount = VirtualScreenManager.list().size
                context.getString(R.string.chat_attach_virtual_screen_closed, existing.size)
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        },
    )
}
