package com.openminis.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * T51: Share Injection + Move-to capsule.
 *
 * [T-chat-screensplit-share] Extracted verbatim from ChatScreen.kt
 * (sohbet-penceresi-atolye, Faz 1.4) — the Drain of any pending share
 * buffered by ShareCoordinator:
 * cold start = bufferVersion already non-zero on first composition; warm
 * start = version increments while the user is mid-session. Runs on every
 * bufferVersion bump.
 *
 * Same package + same composable scope: `context`, `sessionId` and
 * `viewModel` are the only captures, passed in as parameters.
 */
@Composable
internal fun ShareInjectionEffect(sessionId: String, viewModel: ChatViewModel) {
    val context = LocalContext.current
    val shareBufferVersion by com.openminis.app.share.ShareCoordinator.bufferVersion.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(shareBufferVersion) {
        if (shareBufferVersion == 0) return@LaunchedEffect
        // [XSessionDiag] sessionId is passed for LOGGING ONLY — consumeBuffer
        // ignores it for every decision (see its KDoc). It records which chat
        // actually drained the global share buffer.
        val pending = com.openminis.app.share.ShareCoordinator.consumeBuffer(context, diagSessionId = sessionId)
            ?: return@LaunchedEffect
        com.openminis.app.logging.AppLogger.info(
            "ChatScreen", "[Share] injecting ${pending.items.size} item(s) into chat session=$sessionId")
        val sharedDir = com.openminis.app.share.SharedShareStore.sharedFileDirectory(context)
        // [T-android-share-buffer-merge] Accumulate locally rather than
        // reading `inputText` inside the loop. `inputText` is captured from
        // composition and does NOT observe the setInputText calls made here,
        // so every text item was appended to the same stale base and only the
        // last one survived — a two-text share landed as just the second one
        // even after the store-level merge delivered both.
        var draft = viewModel.inputText.value
        for (item in pending.items) {
            when (item.kind) {
                com.openminis.app.share.PendingShare.Item.Kind.INLINE_TEXT -> {
                    val sep = if (draft.isNotEmpty()) "\n" else ""
                    val needsTrailingSpace = item.value.startsWith("http://") ||
                        item.value.startsWith("https://")
                    draft = draft + sep + item.value +
                        if (needsTrailingSpace) " " else ""
                    viewModel.setInputText(draft)
                }
                com.openminis.app.share.PendingShare.Item.Kind.ATTACHMENT -> {
                    viewModel.addAttachmentFromStagedShare(java.io.File(sharedDir, item.value))
                }
            }
        }
        // [XSessionDiag] Hypothesis 2: the composer state AFTER injection. If the
        // reported corrupted input was assembled here, this line holds it verbatim
        // (head-truncated) together with the session that received it — which is
        // the direct check against a user's "I only typed hi" report.
        com.openminis.app.logging.AppLogger.info(
            "XSessionDiag",
            "[XSessionDiag] share/injected: session=${sessionId.take(8)} " +
                "items=${pending.items.size} draftLen=${draft.length} " +
                "draftHead=\"${draft.take(200).replace("\n", "\\n")}\"",
        )
        viewModel.markShareInjected()
        com.openminis.app.share.SharedShareStore.cleanSharedFiles(context)
    }
}

/**
 * Drain any pending Move-to transfer when entering this session — the
 * source ChatScreen stashed (inputText + attachments) into the global
 * ChatViewModelStore.pendingTransfer slot before navigating here.
 *
 * [T-chat-screensplit-moveto] Extracted verbatim from ChatScreen.kt
 * (sohbet-penceresi-atolye, Faz 1.4, step 2). `inputText` stays a parameter
 * on purpose: the block reads the COMPOSITION-captured value as the base of
 * the merge, not `viewModel.inputText.value`, and that read order is not
 * changed here.
 */
@Composable
internal fun MoveToTransferEffect(sessionId: String, viewModel: ChatViewModel, inputText: String) {
    androidx.compose.runtime.LaunchedEffect(sessionId) {
        // [T-android-moveto-stash-binding] Pass this screen's session so the
        // store only hands over a stash addressed to it (and drops stale ones).
        val transfer = ChatViewModelStore.consumePendingTransfer(sessionId) ?: return@LaunchedEffect
        com.openminis.app.logging.AppLogger.info(
            "ChatScreen",
            "[MoveTo] draining transfer into session=$sessionId text=${transfer.inputText.length}ch attachments=${transfer.attachments.size}")
        // Clear any stale unsent attachments on the target session before
        // injecting (mirrors iOS injectPendingTransferIfNeeded).
        viewModel.clearAttachments()
        if (transfer.inputText.isNotEmpty()) {
            val sep = if (viewModel.inputText.value.isNotEmpty()) "\n" else ""
            viewModel.setInputText(inputText + sep + transfer.inputText)
        }
        for (a in transfer.attachments) viewModel.addAttachment(a)
        viewModel.markShareInjected()
    }
}
