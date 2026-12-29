package com.openminis.app.desktop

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

/** [T-desktop-layout-store] Kalıcılık gidiş-dönüşü, yeni öğe yerleşimi, touch/pin. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class DesktopLayoutStoreTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("desktop_layout", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() = setUp()

    @Test
    fun sync_places_new_items_and_survives_reload() {
        val first = DesktopLayoutStore.sync(context, listOf("miniapp:a" to "A", "miniapp:b" to "B"))
        assertEquals(2, first.size)
        assertEquals(setOf(0 to 0, 1 to 0), first.map { it.col to it.row }.toSet())
        val again = DesktopLayoutStore.sync(context, listOf("miniapp:a" to "A", "miniapp:b" to "B", "miniapp:c" to "C"))
        assertEquals(3, again.size)
        val loaded = DesktopLayoutStore.load(context)
        assertEquals(again.map { it.id to (it.col to it.row) }, loaded.map { it.id to (it.col to it.row) })
    }

    @Test
    fun removed_appleaves_design_but_keeps_others() {
        DesktopLayoutStore.sync(context, listOf("miniapp:a" to "A", "miniapp:b" to "B"))
        val after = DesktopLayoutStore.sync(context, listOf("miniapp:b" to "B"))
        assertEquals(listOf("miniapp:b"), after.map { it.id })
    }

    @Test
    fun touch_and_pin_persist() {
        DesktopLayoutStore.sync(context, listOf("miniapp:a" to "A"))
        DesktopLayoutStore.touch(context, "miniapp:a", 1234L)
        assertEquals(1234L, DesktopLayoutStore.load(context).single().lastUsedAtMs)
        DesktopLayoutStore.setPinned(context, "miniapp:a", true)
        assertTrue(DesktopLayoutStore.load(context).single().pinned)
        assertTrue(DesktopLayoutStore.load(context).isNotEmpty())
    }

    @Test
    fun broken_json_returns_empty() {
        context.getSharedPreferences("desktop_layout", Context.MODE_PRIVATE)
            .edit().putString("items", "{bozuk").commit()
        assertTrue(DesktopLayoutStore.load(context).isEmpty())
    }
}
