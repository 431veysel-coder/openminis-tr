package com.openminis.app.ciseat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Tur 3: git sohbeti deposu — oturum başına kalıcılık, 80 mesaj sınırı,
 * temizleme ve busy bayrağı.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class GitChatStoreTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "gitchat").deleteRecursively()
        GitChatStore.clear(context, "s1")
        GitChatStore.clear(context, "s2")
    }

    @After
    fun tearDown() {
        File(context.filesDir, "gitchat").deleteRecursively()
        GitChatStore.setBusy(false)
    }

    @Test
    fun `messages are persisted per session and reload`() {
        GitChatStore.load(context, "s1")
        GitChatStore.append(context, "s1", GitChatStore.Msg("user", "merhaba"))
        GitChatStore.append(context, "s1", GitChatStore.Msg("assistant", "selam"))
        assertEquals(2, GitChatStore.messages.value.size)

        // başka oturuma geç, sonra geri dön → diskten okunur
        GitChatStore.load(context, "s2")
        assertTrue(GitChatStore.messages.value.isEmpty())
        GitChatStore.load(context, "s1")
        assertEquals(listOf("user", "assistant"), GitChatStore.messages.value.map { it.role })
        assertEquals("selam", GitChatStore.messages.value.last().text)
    }

    @Test
    fun `session ids with slashes are stored safely`() {
        val sid = "team/a b"
        GitChatStore.load(context, sid)
        GitChatStore.append(context, sid, GitChatStore.Msg("user", "x"))
        val files = File(context.filesDir, "gitchat").listFiles()?.map { it.name } ?: emptyList()
        assertTrue("slash dosya adına girmemeli: $files", files.none { it.contains('/') })
    }

    @Test
    fun `history is capped at 80 messages keeping the newest`() {
        GitChatStore.load(context, "s1")
        repeat(90) { GitChatStore.append(context, "s1", GitChatStore.Msg("user", "m$it")) }
        val msgs = GitChatStore.messages.value
        assertEquals(80, msgs.size)
        assertEquals("m10", msgs.first().text)
        assertEquals("m89", msgs.last().text)
    }

    @Test
    fun `clear wipes memory and the persisted file`() {
        GitChatStore.load(context, "s1")
        GitChatStore.append(context, "s1", GitChatStore.Msg("user", "x"))
        assertTrue(File(context.filesDir, "gitchat/s1.json").exists())
        GitChatStore.clear(context, "s1")
        assertTrue(GitChatStore.messages.value.isEmpty())
        assertFalse(File(context.filesDir, "gitchat/s1.json").exists())
    }

    @Test
    fun `busy flag toggles`() {
        GitChatStore.setBusy(true)
        assertTrue(GitChatStore.busy.value)
        GitChatStore.setBusy(false)
        assertFalse(GitChatStore.busy.value)
    }

    @Test
    fun `currentSessionId tracks the loaded session`() {
        GitChatStore.load(context, "s1")
        assertNotNull(GitChatStore.currentSessionId())
        assertEquals("s1", GitChatStore.currentSessionId())
    }
}
