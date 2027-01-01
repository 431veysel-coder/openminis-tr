package com.openminis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [T-chatlink-scheme-whitelist] Contract for the chat link scheme whitelist
 * (sohbet-penceresi-atolye, Faz 0.1).
 *
 * Before the whitelist the fall-through in `ChatLinkResolver.resolve` was
 * always [ChatLinkAction.Web]: a `javascript:`, `intent:`, `tel:`, `data:` or
 * unresolved `minis://` link was handed to the preview WebView, which answered
 * `ERR_UNKNOWN_URL_SCHEME` — a tap that did nothing. Now only `http`/`https`
 * (in-app preview) and `mailto` (system mail app) are dispatched; everything
 * else is [ChatLinkAction.Rejected] with a reason the UI turns into a toast
 * plus the raw URL on the clipboard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ChatLinkSchemeTest {

    private fun rejected(url: String): ChatLinkAction.Rejected {
        val action = ChatLinkResolver.resolve(url)
        assertTrue("expected Rejected for <$url> but was $action", action is ChatLinkAction.Rejected)
        return action as ChatLinkAction.Rejected
    }

    @Test
    fun `https link goes to the in-app Web preview`() {
        val action = ChatLinkResolver.resolve("https://example.com/page?a=1")
        assertTrue(action is ChatLinkAction.Web)
        assertEquals("https://example.com/page?a=1", (action as ChatLinkAction.Web).url)
    }

    @Test
    fun `http link goes to the in-app Web preview`() {
        assertTrue(ChatLinkResolver.resolve("http://example.com") is ChatLinkAction.Web)
    }

    @Test
    fun `scheme match is case-insensitive`() {
        val action = ChatLinkResolver.resolve("HTTPS://Example.com/x")
        assertTrue(action is ChatLinkAction.Web)
    }

    @Test
    fun `mailto is dispatched to the system mail app`() {
        val action = ChatLinkResolver.resolve("mailto:someone@example.com")
        assertTrue(action is ChatLinkAction.ExternalApp)
        assertEquals("mailto:someone@example.com", (action as ChatLinkAction.ExternalApp).url)
    }

    @Test
    fun `javascript scheme is rejected with the scheme name`() {
        val action = rejected("javascript:alert(1)")
        assertEquals(ChatLinkRejectReason.UNSUPPORTED_SCHEME, action.reason)
        assertEquals("javascript", action.scheme)
    }

    @Test
    fun `intent scheme is rejected`() {
        val action = rejected("intent://scan/#Intent;scheme=zxing;end")
        assertEquals(ChatLinkRejectReason.UNSUPPORTED_SCHEME, action.reason)
        assertEquals("intent", action.scheme)
    }

    @Test
    fun `tel and geo schemes are rejected`() {
        assertEquals(ChatLinkRejectReason.UNSUPPORTED_SCHEME, rejected("tel:+905551112233").reason)
        assertEquals(ChatLinkRejectReason.UNSUPPORTED_SCHEME, rejected("geo:41.0,29.0").reason)
    }

    @Test
    fun `data scheme is rejected`() {
        assertEquals(
            ChatLinkRejectReason.UNSUPPORTED_SCHEME,
            rejected("data:text/html,<script>alert(1)</script>").reason,
        )
    }

    @Test
    fun `missing file url is rejected as file-not-found`() {
        val action = rejected("file:///var/minis/workspace/no-such-file-9471.txt")
        assertEquals(ChatLinkRejectReason.FILE_NOT_FOUND, action.reason)
        assertEquals("file", action.scheme)
    }

    @Test
    fun `missing absolute sandbox path is rejected as file-not-found`() {
        assertEquals(
            ChatLinkRejectReason.FILE_NOT_FOUND,
            rejected("/var/minis/workspace/no-such-file-9471.txt").reason,
        )
    }

    @Test
    fun `unresolved minis link is rejected as minis-unresolved`() {
        val action = rejected("minis://attachments/no-such-image-9471.png")
        assertEquals(ChatLinkRejectReason.MINIS_UNRESOLVED, action.reason)
        assertEquals("minis", action.scheme)
    }

    @Test
    fun `empty and whitespace link is rejected as empty`() {
        assertEquals(ChatLinkRejectReason.EMPTY, rejected("").reason)
        assertEquals(ChatLinkRejectReason.EMPTY, rejected("   ").reason)
    }

    @Test
    fun `relative text without a scheme is rejected as no-scheme`() {
        val action = rejected("example.com/page")
        assertEquals(ChatLinkRejectReason.NO_SCHEME, action.reason)
        assertEquals(null, action.scheme)
    }

    @Test
    fun `rejection keeps the raw url so the UI can copy it`() {
        assertEquals("javascript:alert(1)", rejected("javascript:alert(1)").url)
    }
}
