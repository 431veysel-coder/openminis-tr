package com.openminis.app.miniapp

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tur 4: mini uygulama canlı destek yardımcıları — rol bazlı model tercihi
 * (prefs turu, boş = varsayılan model) ve model çıktısından HTML ayıklama.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MiniAppLiveAssistTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        MiniAppLiveAssist.resetForTest()
        for (role in MiniAppLiveAssist.ROLES) MiniAppLiveAssist.setRoleModel(context, role.id, null)
    }

    @After
    fun tearDown() {
        MiniAppLiveAssist.resetForTest()
    }

    @Test
    fun `role map covers every role and defaults to blank`() {
        val roles = MiniAppLiveAssist.roleModels(context)
        assertEquals(MiniAppLiveAssist.ROLES.map { it.id }.toSet(), roles.keys)
        assertTrue("kayıt yokken tüm roller boş olmalı", roles.values.all { it.isBlank() })
    }

    @Test
    fun `role model choice round-trips through prefs`() {
        MiniAppLiveAssist.setRoleModel(context, "design", "entry-1")
        MiniAppLiveAssist.setRoleModel(context, "code", "entry-2")
        val m = MiniAppLiveAssist.roleModels(context)
        assertEquals("entry-1", m["design"])
        assertEquals("entry-2", m["code"])
        assertEquals("", m["plan"])
    }

    @Test
    fun `blank model id clears the role choice back to default`() {
        MiniAppLiveAssist.setRoleModel(context, "code", "entry-2")
        MiniAppLiveAssist.setRoleModel(context, "code", "  ")
        assertEquals("", MiniAppLiveAssist.roleModels(context)["code"])
    }

    @Test
    fun `role ids and prompts are non-empty`() {
        assertTrue(MiniAppLiveAssist.ROLES.size >= 4)
        for (r in MiniAppLiveAssist.ROLES) {
            assertTrue(r.id.isNotBlank() && r.label.isNotBlank() && r.systemPrompt.isNotBlank())
        }
        assertEquals(MiniAppLiveAssist.ROLES.size, MiniAppLiveAssist.ROLES.map { it.id }.toSet().size)
    }

    @Test
    fun `extractHtml keeps the html and rejects prose-only answers`() {
        val fenced = "```html\n<!doctype html><html><body>yeni</body></html>\n```"
        assertEquals("<!doctype html><html><body>yeni</body></html>", MiniAppLiveAssist.extractHtml(fenced))
        assertNull(MiniAppLiveAssist.extractHtml("Bu isteği yapamam."))
        assertNull(MiniAppLiveAssist.extractHtml("<html><body>eksik"))
    }
}
