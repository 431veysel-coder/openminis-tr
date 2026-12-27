package com.openminis.app.miniapp

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Tur 3: mini uygulama betik defteri sözleşmesi — doğrulama, kapasite,
 * tür filtresi (enabledJs / onOpenShell), etkinleştirme ve silme.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MiniAppScriptsTest {

    private lateinit var context: Context

    /** Her test kendi uygulama klasörünü kullanır (dosya durumu testler arası sızmaz). */
    private var appId: String = "app-test"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        appId = "app-test-" + System.nanoTime()
    }

    @After
    fun tearDown() {
        File(context.filesDir, "miniapps").deleteRecursively()
    }

    private fun script(
        id: String = "",
        name: String = "s",
        kind: String = "js",
        body: String = "console.log(1)",
        onOpen: Boolean = false,
        enabled: Boolean = true,
    ) = MiniAppScripts.Script(id = id, name = name, kind = kind, body = body, onOpen = onOpen, enabled = enabled)

    @Test
    fun `blank and oversized bodies are rejected`() {
        assertTrue(MiniAppScripts.add(context, appId, script(body = "   ")).isFailure)
        assertTrue(MiniAppScripts.add(context, appId, script(body = "x".repeat(4001))).isFailure)
        assertTrue(MiniAppScripts.load(context, appId).isEmpty())
    }

    @Test
    fun `add assigns id and round-trips through disk`() {
        val res = MiniAppScripts.add(context, appId, script(name = "vurgu", kind = "js", body = "document.body.style.background='#000'"))
        assertTrue(res.isSuccess)
        val s = res.getOrThrow()
        assertTrue(s.id.isNotBlank())

        val loaded = MiniAppScripts.load(context, appId)
        assertEquals(1, loaded.size)
        assertEquals(s.id, loaded.single().id)
        assertEquals("vurgu", loaded.single().name)
        assertTrue(loaded.single().body.contains("document.body"))
    }

    @Test
    fun `adding same id replaces instead of duplicating`() {
        val a = MiniAppScripts.add(context, appId, script(id = "s1", name = "a", body = "1")).getOrThrow()
        val b = MiniAppScripts.add(context, appId, script(id = "s1", name = "b", body = "2")).getOrThrow()
        assertEquals(a.id, b.id)
        assertEquals(1, MiniAppScripts.load(context, appId).size)
        assertEquals("b", MiniAppScripts.load(context, appId).single().name)
    }

    @Test
    fun `enabledJs filters to enabled js scripts only`() {
        MiniAppScripts.add(context, appId, script(name = "js-on", kind = "js", body = "A"))
        MiniAppScripts.add(context, appId, script(name = "js-off", kind = "js", body = "B", enabled = false))
        MiniAppScripts.add(context, appId, script(name = "sh-on", kind = "shell", body = "C"))
        assertEquals(listOf("A"), MiniAppScripts.enabledJs(context, appId))
    }

    @Test
    fun `onOpenShell returns enabled shell scripts with onOpen only`() {
        MiniAppScripts.add(context, appId, script(name = "open", kind = "shell", body = "echo open", onOpen = true))
        MiniAppScripts.add(context, appId, script(name = "manual", kind = "shell", body = "echo manual", onOpen = false))
        MiniAppScripts.add(context, appId, script(name = "off", kind = "shell", body = "echo off", onOpen = true, enabled = false))
        MiniAppScripts.add(context, appId, script(name = "js", kind = "js", body = "x", onOpen = true))
        assertEquals(listOf("open"), MiniAppScripts.onOpenShell(context, appId).map { it.name })
    }

    @Test
    fun `setEnabled persists and remove deletes`() {
        val s = MiniAppScripts.add(context, appId, script(body = "x")).getOrThrow()
        assertTrue(MiniAppScripts.setEnabled(context, appId, s.id, false))
        assertFalse(MiniAppScripts.load(context, appId).single().enabled)
        assertFalse(MiniAppScripts.setEnabled(context, appId, "yok", true))

        assertTrue(MiniAppScripts.remove(context, appId, s.id))
        assertTrue(MiniAppScripts.load(context, appId).isEmpty())
        assertFalse(MiniAppScripts.remove(context, appId, s.id))
    }

    @Test
    fun `script cap 16 is enforced`() {
        var added = 0
        repeat(25) { if (MiniAppScripts.add(context, appId, script(id = "s$it", name = "n$it", body = "x")).isSuccess) added++ }
        assertEquals(16, added)
        assertEquals(16, MiniAppScripts.load(context, appId).size)
    }
}
