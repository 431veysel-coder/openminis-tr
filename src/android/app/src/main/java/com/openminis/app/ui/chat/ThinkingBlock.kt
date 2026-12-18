package com.openminis.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.R
import com.openminis.app.cottranslate.CotTranslationPrefs
import com.openminis.app.cottranslate.OkHttpTranslationHttp
import com.openminis.app.cottranslate.ReasoningTranslationController
import com.openminis.app.cottranslate.ThinkingTranslationHandle
import com.openminis.app.ui.theme.m3Icon
import kotlinx.coroutines.delay

// ─── Thinking Block (iOS: collapsible "Deep Thinking" section, blue tint) ────

@Composable
internal fun ThinkingBlock(
    block: AssistantBlock,
    isStreaming: Boolean,
    isLast: Boolean = true,
    /** [T-cot-translate-llm] The chat's live provider for the LLM translate
     *  route; null (sub-agent bar, unavailable VM) = anonymous routes only. */
    llmProvider: com.openminis.app.provider.LLMProvider? = null,
    llmModelName: String = "",
) {
    // Per-block expand state, keyed by block.id so the user's manual toggle on
    // an earlier (finished) thinking block survives recomposition while a
    // later block is still streaming.
    // [T-thinking-auto-expand-toggle] The initial auto-expand of a new
    // streaming block is gated on the Appearance setting (default ON).
    val context = LocalContext.current
    val autoExpandThinking = com.openminis.app.ui.settings.rememberAppearanceBool(
        com.openminis.app.ui.settings.KEY_AUTO_EXPAND_THINKING, true,
    )
    val showFullThinking = com.openminis.app.ui.settings.rememberAppearanceBool(
        com.openminis.app.ui.settings.KEY_SHOW_FULL_THINKING, false,
    )
    var expanded by remember(block.id) {
        mutableStateOf(if (isStreaming) showFullThinking || (autoExpandThinking && isLast) else false)
    }
    var userTouched by remember(block.id) { mutableStateOf(false) }
    var wasStreaming by remember(block.id) { mutableStateOf(isStreaming) }
    LaunchedEffect(block.id, isStreaming) {
        // Collapse only on a real active->finished edge (showFullThinking keeps it open).
        if (wasStreaming && !isStreaming && !userTouched && !showFullThinking) {
            delay(500)
            expanded = false
        }
        wasStreaming = isStreaming
    }
    val thinkingBlue = Color(0xFF007AFF)
    val charCount = block.content.length
    val charLabel = when {
        charCount >= 1000 -> "${charCount / 1000}K"
        else -> "$charCount"
    }

    val thinkingHardCap = 100_000
    val overHardCap = charCount > thinkingHardCap
    var showFullContent by remember(block.id) { mutableStateOf(false) }
    val transScope = rememberCoroutineScope()
    val transContext = LocalContext.current
    // [T-cot-translate-live-gate] Re-read the master switch when the settings
    // revision bumps so toggling it in Settings reaches an open transcript.
    val transRevision = CotTranslationPrefs.revision.collectAsStateWithLifecycle().value
    val transEnabled = remember(transRevision) { CotTranslationPrefs.enabled(transContext) }
    // [T-translate-icon-state] Saved so the "translated" view survives
    // LazyColumn recycling, rotation and re-entering the chat: the thinking
    // block keeps its translation (and its small active icon) after the
    // stream is finished, not only while it is being rendered fresh.
    var showTranslated by rememberSaveable(block.id) { mutableStateOf(false) }
    var transState by remember(block.id) { mutableStateOf<ReasoningTranslationController.CotTranslationState?>(null) }
    // [T-cot-translate] Stable key — a content-hash suffix rebuilt the handle on every chunk and killed streaming translation.
    val transHandle = remember(block.id) {
        ThinkingTranslationHandle(
            block.id, transScope, OkHttpTranslationHttp,
        ).onState { s -> transState = s }
    }
    DisposableEffect(block.id) { onDispose { transHandle.dispose() } }

    // [T-translate-icon-restore] After recycling the handle is fresh; if the
    // saved state says "translated", re-arm the pipeline so the text renders
    // again instead of an empty translated block.
    LaunchedEffect(block.id) {
        if (showTranslated) transHandle.restore(transContext, block.content, isStreaming, llmProvider, llmModelName)
    }
    // [T-cot-translate] Feed the growing source outside the expanded
    // container: a collapse must not freeze an in-flight translation.
    LaunchedEffect(block.id, showTranslated, block.content.length, isStreaming) {
        if (showTranslated) transHandle.update(block.content, isStreaming)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            // [P1-3] vertical self-padding removed: the row rhythm owns
            // inter-row gaps (2.5dp between consecutive process rows).
            .background(thinkingBlue.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
            .border(0.5.dp, thinkingBlue.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        // Header row — only the header reacts to taps. Mirrors iOS, where
        // .onTapGesture is on the header HStack, not the whole VStack.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    userTouched = true
                    // [T-thinking-render-perf-android] Over the hard cap the
                    // inline scroller is bypassed entirely; tapping the header
                    // opens the native full-content viewer instead.
                    if (overHardCap) showFullContent = true
                    else expanded = !expanded
                },
        ) {
            if (isStreaming && block.toolStatus != ToolBlockStatus.SUCCESS) {
                // iOS: ProgressView().controlSize(.mini) while streaming
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    color = thinkingBlue,
                    strokeWidth = 1.5.dp,
                )
                Spacer(modifier = Modifier.width(6.dp))
            } else {
                Icon(
                    imageVector = m3Icon(Icons.Default.Psychology),
                    contentDescription = null,
                    tint = thinkingBlue,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = stringResource(R.string.chat_thinking_header),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = thinkingBlue,
            )
            // [T-translate-icon] Başlıktaki küçük dil simgesi: başlık yazısının
            // hemen yanında durur, dokununca düşünme bölümünü açıp istenen dile
            // çevirir (ana ayar kapalı olsa da çalışır: explicit=true).
            if (!overHardCap && block.content.isNotBlank()) {
                Spacer(modifier = Modifier.width(4.dp))
                TranslateIconButton(
                    onClick = {
                        userTouched = true
                        if (!expanded) expanded = true
                        showTranslated = transHandle.toggle(
                            transContext, block.content, isStreaming, llmProvider, llmModelName, explicit = true,
                        )
                    },
                    active = showTranslated,
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            // [T-cot-translate] Explicit per-block trigger — expansion never sends.
            if (transEnabled && !overHardCap && block.content.isNotBlank()) {
                Text(
                    text = stringResource(
                        if (showTranslated) R.string.cot_translate_show_original
                        else R.string.cot_translate_show_translation,
                    ),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (showTranslated) thinkingBlue else thinkingBlue.copy(alpha = 0.75f),
                    modifier = Modifier.clickable {
                        userTouched = true
                        showTranslated = transHandle.toggle(
                            transContext, block.content, isStreaming, llmProvider, llmModelName, explicit = true,
                        )
                    },
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            // [P-process-card] Thinking duration, settled by the agent loop
            // when the first text/tool call ends the reasoning phase.
            formatProcessDuration(block.durationMs)?.let { dur ->
                Text(
                    text = dur,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    color = thinkingBlue.copy(alpha = 0.6f),
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            if (charCount > 0) {
                Text(
                    text = charLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    color = thinkingBlue.copy(alpha = 0.6f),
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            if (overHardCap) {
                // [T-thinking-render-perf-android] No expand/collapse chevron —
                // offer the native full-content viewer instead.
                Text(
                    text = stringResource(R.string.thinking_view_full),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = thinkingBlue,
                )
            } else {
                Icon(
                    imageVector = if (expanded) m3Icon(Icons.Default.KeyboardArrowUp) else m3Icon(Icons.Default.KeyboardArrowDown),
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = thinkingBlue.copy(alpha = 0.5f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }

        // Expanded content. Mirrors iOS ThinkingBlockView: an inner scroller
        // capped at 300dp, auto-follow while streaming, pause-on-user-scroll.
        AnimatedVisibility(visible = expanded && !overHardCap) {
            val scrollState = rememberScrollState()
            // [T-thinking-render-perf-android] Render only the tail window.
            val renderedContent = block.content
            val effectiveWindow = if (showFullThinking) thinkingHardCap else 8000 // 8k tail window
            val isTruncated = renderedContent.length > effectiveWindow
            val displayContent = visibleThinkingTail(renderedContent, effectiveWindow)
            ThinkingAutoFollow(
                blockId = block.id,
                contentVersionValue = block.content.length,
                // [T-cot-translate] auto-follow pauses in the translated view —
                // two competing scroll targets would fight.
                isStreaming = isStreaming && !showTranslated,
                scrollState = scrollState,
            )
            Column(
                modifier = Modifier
                    .padding(top = 6.dp)
                    .heightIn(max = 300.dp)
                    .verticalScroll(scrollState),
            ) {
                if (isTruncated) {
                    Text(
                        text = stringResource(
                            R.string.thinking_truncated_hint,
                            displayContent.length / 1000,
                            charCount / 1000,
                        ),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
                if (showTranslated) {
                    // [T-translate-icon] Çevrilmiş görünüm: metin + sağda etkin
                    // dil simgesi (orijinale dön). Çeviri sürerken "Çevriliyor…"
                    // satırı görünür; hata varsa dokununca yeniden dener.
                    Row(verticalAlignment = Alignment.Top) {
                        Column(modifier = Modifier.weight(1f)) {
                            if (transState?.failed == true) {
                                Text(
                                    text = stringResource(R.string.cot_translate_failed),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                                    modifier = Modifier
                                        .clickable { transHandle.retry(block.content, isStreaming) }
                                        .padding(vertical = 2.dp),
                                )
                            }
                            val translatedText = transState?.text.orEmpty()
                            if (translatedText.isBlank() && transState?.pending == true) {
                                Text(
                                    text = stringResource(R.string.translate_working),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                                )
                            }
                            Text(
                                text = translatedText,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                                lineHeight = 19.sp,
                            )
                        }
                        TranslateIconButton(
                            onClick = {
                                showTranslated = transHandle.toggle(
                                    transContext, block.content, isStreaming, llmProvider, llmModelName, explicit = true,
                                )
                            },
                            modifier = Modifier.padding(start = 4.dp),
                            active = true,
                        )
                    }
                } else {
                    // [T-translate-icon] Yazının yanındaki küçük dil simgesi: dokun → çevir.
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            text = displayContent,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                            lineHeight = 19.sp,
                            modifier = Modifier.weight(1f),
                        )
                        if (block.content.isNotBlank()) {
                            TranslateIconButton(
                                onClick = {
                                    showTranslated = transHandle.toggle(
                                        transContext, block.content, isStreaming, llmProvider, llmModelName, explicit = true,
                                    )
                                },
                                modifier = Modifier.padding(start = 4.dp),
                            )
                        }
                    }
                }
            }
        }

        // [T-thinking-render-perf-android] Hard-cap full-content viewer. A
        // native TextView (selectable, scrollable) renders arbitrarily large
        // thinking text without the Compose `Text` measure freeze.
        if (overHardCap && showFullContent) {
            ThinkingFullContentDialog(
                content = block.content,
                onDismiss = { showFullContent = false },
            )
        }
    }
}
