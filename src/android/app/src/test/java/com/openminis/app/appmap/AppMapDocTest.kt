package com.openminis.app.appmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-app-map-editable] Uygulama haritası belge işlemleri testleri. */
class AppMapDocTest {

    private val sample = listOf(
        AppMapEntry("chat", "chat/{sessionId}", "Sohbet", "ui/chat/ChatScreen.kt", listOf("Gönder"), listOf("chat_send")),
        AppMapEntry("gitpanel", "git_panel/{sessionId}", "Git", "ui/git/GitPanelScreen.kt", listOf("Refresh"), listOf("git_panel_title")),
    )

    @Test
    fun roundTripKeepsFieldsAndNote() {
        val withNote = sample.mapIndexed { i, e -> if (i == 0) e.copy(note = "giriş ekranı") else e }
        val decoded = AppMapDoc.parse(AppMapDoc.encode(withNote))
        assertEquals(withNote, decoded)
    }

    @Test
    fun applyEditUpdatesOnlyGivenFields() {
        val next = AppMapDoc.applyEdit(sample, "chat", AppMapDoc.Edit(title = "Sohbet v2", note = "not"))!!
        val chat = next.first { it.id == "chat" }
        assertEquals("Sohbet v2", chat.title)
        assertEquals("chat/{sessionId}", chat.route)
        assertEquals("not", chat.note)
        assertEquals(listOf("Gönder"), chat.buttons)
        assertEquals(sample[1], next.first { it.id == "gitpanel" })
    }

    @Test
    fun applyEditUnknownReturnsNull() {
        assertNull(AppMapDoc.applyEdit(sample, "yok", AppMapDoc.Edit(title = "x")))
    }

    @Test
    fun searchFindsByTitleRouteButtonAndNote() {
        assertEquals(listOf("chat"), AppMapDoc.search(sample, "Gönder").map { it.id })
        assertEquals(listOf("gitpanel"), AppMapDoc.search(sample, "git_panel").map { it.id })
        val noted = listOf(sample[1].copy(note = "build sekmesi burada"))
        assertEquals(listOf("gitpanel"), AppMapDoc.search(noted, "build").map { it.id })
    }

    @Test
    fun addRejectsDuplicateAndRemoveWorks() {
        val added = AppMapDoc.add(sample, AppMapEntry("custom", "custom", "Özel", "", emptyList(), emptyList()))
        assertNotNull(added)
        assertEquals(3, added!!.size)
        assertNull(AppMapDoc.add(sample, AppMapEntry("chat", "", "x", "", emptyList(), emptyList())))
        assertNull(AppMapDoc.remove(sample, "yok"))
        assertEquals(listOf("gitpanel"), AppMapDoc.remove(sample, "chat")!!.map { it.id })
    }

    @Test
    fun overviewListsIdTitleRoute() {
        val text = AppMapDoc.overview(sample)
        assertTrue(text.contains("chat · Sohbet · chat/{sessionId} · 1 düğme"))
        assertTrue(text.contains("gitpanel · Git · git_panel/{sessionId}"))
    }
}
