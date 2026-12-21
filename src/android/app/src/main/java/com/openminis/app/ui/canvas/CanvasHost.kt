package com.openminis.app.ui.canvas

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.deeplink.DeepLinkCoordinator
import com.openminis.app.ui.chat.ChatViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [T-live-canvas] Sohbet ekranından Canlı Tuval'i açma isteği. ChatScreen
 * (satır tavanlı) değiştirilmeden açılabilsin diye küçük bir istek akışı:
 * composer'daki "Tuval" düğmesi [open] çağırır, [CanvasHost] dinler.
 */
data class CanvasRequest(val sessionId: String)

object CanvasLaunchBus {
    private val _request = MutableStateFlow<CanvasRequest?>(null)
    val request: StateFlow<CanvasRequest?> = _request.asStateFlow()

    fun open(sessionId: String) {
        if (sessionId.isBlank()) return
        _request.value = CanvasRequest(sessionId)
    }

    fun close() {
        _request.value = null
    }
}

/**
 * [T-live-canvas] ChatSheetsHost içinden çağrılan tam ekran tuval host'u.
 * İstek yoksa hiçbir şey çizmez. Tam ekran Dialog: usePlatformDefaultWidth
 * false → ekranın tamamı WebView'e kalır.
 */
@Composable
fun CanvasHost(viewModel: ChatViewModel, sessionId: String) {
    // [T-live-canvas] minis://canvas (derin bağlantı) → bu oturumda tuvali aç.
    val pending by DeepLinkCoordinator.pendingCanvasSession.collectAsStateWithLifecycle()
    LaunchedEffect(pending, sessionId) {
        val p = pending ?: return@LaunchedEffect
        if (p.isEmpty() || p == sessionId) {
            DeepLinkCoordinator.consumePendingCanvasSession()
            CanvasLaunchBus.open(sessionId)
        }
    }
    val req by CanvasLaunchBus.request.collectAsStateWithLifecycle()
    val active = req?.takeIf { it.sessionId == sessionId } ?: return
    // [T-live-canvas-v2] Ajan çalışırken tuvalde "değiştiriliyor…" şeridi.
    val busy by viewModel.isStreaming.collectAsStateWithLifecycle()
    val chatMessages by viewModel.messages.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val canvasTts = androidx.compose.runtime.remember {
        com.openminis.app.speech.TextToSpeechManager().also { it.init(context.applicationContext) }
    }
    Dialog(
        onDismissRequest = { CanvasLaunchBus.close() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        CanvasScreen(
            sessionId = active.sessionId,
            onSendPrompt = { prompt -> viewModel.sendMessage(prompt) },
            onClose = { CanvasLaunchBus.close() },
            busy = busy,
            speak = { reply -> runCatching { canvasTts.speak(reply) } },
            lastAssistantText = {
                chatMessages.lastOrNull { it.role == "assistant" && it.content.isNotBlank() }?.content.orEmpty()
            },
        )
    }
}
