package com.openminis.app.miniapp

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Tur 4: kütüphane taraması — workspace/shared altındaki HTML adaylarını
 * bulup mini uygulamaya çevirme akışı (dosya sistemi + depo).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MiniAppLibraryTest {

    private lateinit var context: Context
    private lateinit var workspace: File
    private lateinit var shared: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        MiniAppStore.resetForTest()
        File(context.filesDir, "miniapps").deleteRecursively()
        workspace = File(context.filesDir, "workspace")
        shared = File(context.filesDir, "shared")
        workspace.deleteRecursively()
        shared.deleteRecursively()
    }

    @After
    fun tearDown() {
        workspace.deleteRecursively()
        shared.deleteRecursively()
        MiniAppStore.resetForTest()
    }

    @Test
    fun `scan finds index html inside folders and loose html files`() {
        File(workspace, "site1").mkdirs()
        File(workspace, "site1/index.html").writeText("<h1>site1</h1>")
        File(workspace, "tek.html").writeText("<h1>tek</h1>")
        File(shared, "ortak/index.html").apply { parentFile?.mkdirs(); writeText("<h1>ortak</h1>") }

        val c = MiniAppLibrary.scan(context)
        assertEquals(3, c.size)
        val names = c.map { it.name }.toSet()
        assertEquals(setOf("site1", "tek", "ortak"), names)
        assertTrue(c.first { it.name == "ortak" }.isShared)
        assertTrue(c.none { it.name == "site1" && it.isShared })
    }

    @Test
    fun `missing roots and empty dirs yield no candidates`() {
        assertTrue(MiniAppLibrary.scan(context).isEmpty())
    }

    @Test
    fun `addAsMiniApp registers once and dedupes by path`() {
        File(workspace, "site1").mkdirs()
        val html = File(workspace, "site1/index.html").apply { writeText("<h1>s</h1>") }
        val cand = MiniAppLibrary.Candidate(name = "site1", htmlPath = html.absolutePath, isShared = false)

        val first = MiniAppLibrary.addAsMiniApp(context, cand)
        assertTrue(first.isSuccess)
        val app = first.getOrThrow()
        assertEquals("web", app.kind)
        assertEquals(html.absolutePath, app.value)

        val second = MiniAppLibrary.addAsMiniApp(context, cand)
        assertTrue(second.isSuccess)
        assertEquals(app.id, second.getOrThrow().id)
        MiniAppStore.ensureLoaded(context)
        assertEquals(1, MiniAppStore.apps.value.size)
    }
}
