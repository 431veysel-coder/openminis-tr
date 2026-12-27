package com.openminis.app.miniapp

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Tur 3: mini uygulama kütüphanesi deposu sözleşmesi — doğrulama, kapasite,
 * aynı id'nin değiştirilmesi, kalıcılık, sıralama ve silme.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MiniAppStoreTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "miniapps").deleteRecursively()
        MiniAppStore.resetForTest()
    }

    @After
    fun tearDown() {
        MiniAppStore.resetForTest()
    }

    /** resetForTest sonrası depo tembel yüklenir; okumadan önce ensureLoaded gerekir. */
    private fun allApps(): List<MiniApp> {
        MiniAppStore.ensureLoaded(context)
        return MiniAppStore.apps.value
    }

    @Test
    fun `invalid apps are rejected`() {
        assertTrue(MiniAppStore.add(context, MiniApp(id = "a", name = "  ")).isFailure)
        assertTrue(MiniAppStore.add(context, MiniApp(id = "a", name = "x", kind = "nope", value = "v")).isFailure)
        assertTrue(MiniAppStore.add(context, MiniApp(id = "a", name = "x", kind = "prompt", value = "v".repeat(8001))).isFailure)
        assertEquals(0, allApps().size)
    }

    @Test
    fun `add assigns an id when blank and persists across reload`() {
        val created = MiniAppStore.add(context, MiniApp(id = "", name = "Hesap makinesi", kind = "web", value = "<b>x</b>"))
        assertTrue(created.isSuccess)
        val app = created.getOrThrow()
        assertTrue(app.id.isNotBlank())
        assertNotNull(MiniAppStore.find(context, app.id))

        MiniAppStore.resetForTest()
        val reloaded = allApps()
        assertEquals(1, reloaded.size)
        assertEquals(app.id, reloaded.single().id)
        assertEquals("Hesap makinesi", reloaded.single().name)
    }

    @Test
    fun `adding the same id replaces instead of duplicating`() {
        val a = MiniAppStore.add(context, MiniApp(id = "same", name = "A", kind = "web", value = "v1")).getOrThrow()
        val b = MiniAppStore.add(context, MiniApp(id = "same", name = "A2", kind = "web", value = "v2")).getOrThrow()
        assertEquals(a.id, b.id)
        assertEquals(1, allApps().size)
        assertEquals("A2", allApps().single().name)
    }

    @Test
    fun `find matches id or name case-insensitively`() {
        MiniAppStore.add(context, MiniApp(id = "x1", name = "Not Defteri", kind = "web", value = "v"))
        assertNotNull(MiniAppStore.find(context, "x1"))
        assertNotNull(MiniAppStore.find(context, "not defteri"))
        assertNull(MiniAppStore.find(context, "yok"))
    }

    @Test
    fun `forContext returns only enabled apps in order`() {
        MiniAppStore.add(context, MiniApp(id = "b", name = "B", kind = "web", value = "v", order = 200))
        MiniAppStore.add(context, MiniApp(id = "a", name = "A", kind = "web", value = "v", order = 10))
        MiniAppStore.add(context, MiniApp(id = "c", name = "C", kind = "web", value = "v", order = 50, enabled = false))
        assertEquals(listOf("a", "b"), MiniAppStore.forContext(context).map { it.id })
    }

    @Test
    fun `setEnabled is persisted and remove deletes the row`() {
        val a = MiniAppStore.add(context, MiniApp(id = "a", name = "A", kind = "web", value = "v")).getOrThrow()
        assertTrue(MiniAppStore.setEnabled(context, a.id, false))
        assertFalse(allApps().single().enabled)
        MiniAppStore.resetForTest()
        assertFalse(allApps().single().enabled)

        assertTrue(MiniAppStore.remove(context, a.id))
        assertTrue(allApps().isEmpty())
        assertFalse(MiniAppStore.remove(context, a.id))
    }

    @Test
    fun `capacity cap is enforced`() {
        var added = 0
        repeat(80) {
            if (MiniAppStore.add(context, MiniApp(id = "app$it", name = "App $it", kind = "web", value = "v")).isSuccess) added++
        }
        assertEquals(64, added)
        assertEquals(64, allApps().size)
        // var olan id hâlâ güncellenebilir
        assertTrue(MiniAppStore.add(context, MiniApp(id = "app0", name = "App 0 yeni", kind = "web", value = "v")).isSuccess)
    }
}
