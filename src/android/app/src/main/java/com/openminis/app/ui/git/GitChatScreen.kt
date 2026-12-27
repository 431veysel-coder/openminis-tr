package com.openminis.app.ui.git

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteSweep
import com.openminis.app.ui.uipatch.uiText
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.R
import com.openminis.app.ciseat.BuildSeatStore
import com.openminis.app.ciseat.GitChatEngine
import com.openminis.app.ciseat.GitChatStore
import com.openminis.app.ui.theme.m3Icon
import kotlinx.coroutines.launch

/**
 * [T-git-chat-panel] Git panelinin AYRI sohbet penceresi.
 *
 * Ana sohbet modelinden bağımsız çalışır (git panelinin kendi modeli —
 * `BuildSeatStore.modelEntryUuid`). Kullanıcı buradan git deposu hakkında
 * soru sorar; model `TOOL:` satırlarıyla git işlemlerini (status, diff, log,
 * stage, commit ...) tetikler ve motor sonuçları modele geri besler. Böylece
 * modelin yaptığı her işlem bu pencerede canlı görünür.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun GitChatScreen(
    sessionId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messages by GitChatStore.messages.collectAsStateWithLifecycle()
    val busy by GitChatStore.busy.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(sessionId) { GitChatStore.load(context, sessionId) }
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || busy) return
        input = ""
        GitChatStore.append(context, sessionId, GitChatStore.Msg("user", text))
        GitChatStore.setBusy(true)
        scope.launch {
            val res = GitChatEngine.ask(context, sessionId, text)
            GitChatStore.append(
                context, sessionId,
                GitChatStore.Msg(
                    "assistant",
                    res.getOrElse { "Hata: ${it.message}" },
                ),
            )
            GitChatStore.setBusy(false)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(uiText(R.string.git_chat_title), fontSize = 16.sp)
                        Text(
                            text = BuildSeatStore.config.value.modelEntryUuid?.let { id ->
                                uiText(R.string.git_chat_model_selected)
                            } ?: uiText(R.string.git_chat_model_default),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            m3Icon(Icons.AutoMirrored.Filled.ArrowBack),
                            contentDescription = stringResource(R.string.git_panel_back),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { GitChatStore.clear(context, sessionId) }) {
                        Icon(
                            m3Icon(Icons.Filled.DeleteSweep),
                            contentDescription = stringResource(R.string.git_chat_clear),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
            if (messages.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.git_chat_empty),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(messages) { m ->
                        val isUser = m.role == "user"
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                        ) {
                            Text(
                                text = m.text,
                                fontSize = 13.sp,
                                color = if (isUser) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth(0.9f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (isUser) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceContainerHigh
                                    )
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                    if (busy) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                Text(
                                    text = stringResource(R.string.git_chat_thinking),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.git_chat_hint), fontSize = 13.sp) },
                    maxLines = 4,
                )
                IconButton(onClick = { send() }, enabled = !busy && input.isNotBlank()) {
                    Icon(
                        m3Icon(Icons.AutoMirrored.Filled.Send),
                        contentDescription = stringResource(R.string.git_chat_send),
                    )
                }
            }
        }
    }
}
