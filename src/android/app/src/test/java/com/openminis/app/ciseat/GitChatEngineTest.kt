package com.openminis.app.ciseat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Tur 4: git sohbeti motorunun TOOL: dağıtımı — saf dal davranışları
 * (repoya dokunmadan). Modelin ürettiği `TOOL:` satırı bu dağıtıcıya girer;
 * yanlış eşleşme kullanıcının çalışma ağacında istenmeyen işlem yapar.
 */
class GitChatEngineTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `unknown tool name is reported, not executed`() {
        val out = GitChatEngine.runTool(tmp.root, "rm -rf /")
        assertEquals("bilinmeyen araç: rm", out)
    }

    @Test
    fun `tool name matching is case-insensitive`() {
        val out = GitChatEngine.runTool(tmp.root, "PUSH origin main")
        assertTrue(out.startsWith("bilinmeyen araç:"))
    }

    @Test
    fun `stage and unstage require a path`() {
        assertEquals("hata: dosya yolu gerekli", GitChatEngine.runTool(tmp.root, "stage"))
        assertEquals("hata: dosya yolu gerekli", GitChatEngine.runTool(tmp.root, "unstage   "))
    }

    @Test
    fun `commit requires a message`() {
        assertEquals("hata: commit mesajı gerekli", GitChatEngine.runTool(tmp.root, "commit"))
        assertEquals("hata: commit mesajı gerekli", GitChatEngine.runTool(tmp.root, "commit   "))
    }

    @Test
    fun `empty command is an unknown tool`() {
        assertEquals("bilinmeyen araç: ", GitChatEngine.runTool(tmp.root, ""))
    }
}
