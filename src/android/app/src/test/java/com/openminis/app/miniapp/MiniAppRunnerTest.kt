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
 * Tur 4: mini uygulama çalıştırıcısı — kayıt bulunamadı / kapalı / metin /
 * zincir koruması dalları. Sandbox komutu ve route açma dalları burada
 * tetiklenmez (gerçek oturum/Activity ister).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MiniAppRunnerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        MiniAppStore.resetForTest()
        File(context.filesDir, "miniapps").deleteRecursively()
    }

    @After
    fun tearDown() {
        MiniAppStore.resetForTest()
    }

    @Test
    fun `missing app names the missing id in the message`() {
        assertEquals("Mini uygulama bulunamadı: yok-boyle", MiniAppRunner.run(context, "yok-boyle"))
    }

    @Test
    fun `disabled app reports that it is turned off`() {
        MiniAppStore.add(context, MiniApp(id = "kapali", name = "Kapalı", kind = "text", value = "x", enabled = false))
        assertEquals("Kapalı kapalı", MiniAppRunner.run(context, "kapali"))
    }

    @Test
    fun `text kind shows its value`() {
        MiniAppStore.add(context, MiniApp(id = "not", name = "Not", kind = "text", value = "merhaba"))
        assertEquals("gösterildi", MiniAppRunner.run(context, "not"))
    }

    @Test
    fun `miniapp chain to a missing target returns hedef yok`() {
        MiniAppStore.add(context, MiniApp(id = "zincir1", name = "Zincir", kind = "miniapp", value = "yok-hedef"))
        assertEquals("hedef yok", MiniAppRunner.run(context, "zincir1"))
    }

    @Test
    fun `miniapp chain cycle stops at the depth limit`() {
        MiniAppStore.add(context, MiniApp(id = "d1", name = "D1", kind = "miniapp", value = "d2"))
        MiniAppStore.add(context, MiniApp(id = "d2", name = "D2", kind = "miniapp", value = "d1"))
        assertEquals("zincir derinliği aşıldı", MiniAppRunner.run(context, "d1"))
    }
}
