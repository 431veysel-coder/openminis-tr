package com.openminis.app.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import com.openminis.app.R

/**
 * [T-chatlink-scheme-whitelist] UI outcome for a refused chat link
 * (sohbet-penceresi-atolye, Faz 0.1).
 *
 * The resolver no longer falls through to [ChatLinkAction.Web] for unknown
 * schemes — it returns [ChatLinkAction.Rejected]. The user must see WHY the
 * tap did nothing, and keep a way to reach the link by hand, so this helper
 * shows a short toast and puts the raw URL on the clipboard.
 *
 * Kept out of `ChatScreen.kt` on purpose: that file sits exactly at its
 * architecture-policy ceiling (`newFileMaxLines` baseline 5572) and may not
 * grow.
 */
internal fun showRejectedChatLink(context: Context, action: ChatLinkAction.Rejected) {
    val text = if (action.reason == ChatLinkRejectReason.UNSUPPORTED_SCHEME) {
        context.getString(R.string.external_link_blocked, action.scheme ?: "?")
    } else {
        context.getString(R.string.external_link_no_app)
    }
    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("chat-link", action.url))
}
