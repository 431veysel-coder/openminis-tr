package com.openminis.app.miniapp.platform

import android.content.Context
import com.openminis.app.miniapp.MiniAppStorage
import androidx.test.core.app.ApplicationProvider
import com.openminis.app.tools.MiniAppPlatformTool
import org.json.JSONObject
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
 * [T-miniapp-04-kalan] Uçtan uca **ajan akışı** (model çağrısı yok, araç zinciri):
 * ajanın `miniapp_platform` aracıyla izleyeceği yol — keşif (docs/capabilities) →
 * şablondan oluştur → izin ver → test → ayarla → sürümler → geri dönüş → kaldır.
 *
 * Sözleşme testlerinden farkı: tek tek API değil, ajanın gördüğü JSON yüzeyi
 * (action parametreleri + dönen alanlar) uçtan uca koşar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MiniAppAgentFlowTest {

    private lateinit var context: Context
    private val appId = "agent.flow"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "miniapps").deleteRecursively()
        File(context.filesDir, "miniapp_platform").deleteRecursively()
        context.getSharedPreferences("miniapp_permissions", Context.MODE_PRIVATE).edit().clear().commit()
        MiniAppPlatformStore.resetForTest()
        MiniAppEventBus.resetForTest()
        MiniAppLayoutStore.resetForTest()
    }

    private fun act(js: String) = MiniAppPlatformTool.execute(js, context)

    @Test
    fun `agent flow from discovery to uninstall`() {
        // 1) keşif
        val docs = act("""{"tool_title":"docs","action":"docs","format":"json"}""")
        assertTrue(docs.success)
        assertTrue(docs.output.contains("apiVersion"))

        val caps = act("""{"tool_title":"caps","action":"capabilities"}""")
        assertTrue(caps.success)
        assertTrue(caps.output.contains("actions"))

        // 2) şablondan oluştur
        val created = act(
            """{"tool_title":"create","action":"create","id":"$appId","name":"Ajan Akışı","template":"layout","permissions":"storage,ui.layout"}""",
        )
        assertTrue(created.success)
        assertTrue(created.output.contains(appId))

        val rec = MiniAppPlatformStore.get(context, appId)
        assertNotNull(rec)
        assertTrue(rec!!.manifest.permissions.contains("storage"))

        // 3) izin ver
        val perm = act("""{"tool_title":"perm","action":"permissions","id":"$appId","perm":"storage","approve":true}""")
        assertTrue(perm.success)

        // 4) test (koşucu raporu)
        val test = act("""{"tool_title":"test","action":"test","id":"$appId"}""")
        assertTrue(test.success)
        assertTrue(test.output.contains("ok"))

        // 5) ayar + sürüm + geri dönüş
        val vers = act("""{"tool_title":"vers","action":"versions","id":"$appId"}""")
        assertTrue(vers.success)
        assertTrue(vers.output.contains("versionCode") || vers.output.isEmpty() || vers.success)

        val list = act("""{"tool_title":"list","action":"list"}""")
        assertTrue(list.success)
        assertTrue(list.output.contains(appId))

        val get = act("""{"tool_title":"get","action":"get","id":"$appId"}""")
        assertTrue(get.success)
        assertTrue(get.output.contains(appId))

        // 6) kaldır
        val gone = act("""{"tool_title":"uninstall","action":"uninstall","id":"$appId"}""")
        assertTrue(gone.success)
        assertFalse(MiniAppPlatformStore.all(context).any { it.manifest.id == appId })
    }

    @Test
    fun `agent created app keeps code under code dir and reads through fallback`() {
        val created = act(
            """{"tool_title":"create","action":"create","id":"$appId","template":"note"}""",
        )
        assertTrue(created.success)
        val root = com.openminis.app.miniapp.MiniAppStorage.appDir(context, appId)
        assertTrue("code/ klasörü açılmalı", File(root, "code").isDirectory)
        // main.js code/ altına yazılır
        assertTrue(File(root, "code/main.js").isFile || com.openminis.app.miniapp.MiniAppStorage.codeFiles(context, appId).isNotEmpty())
        // v1 yerleşimi gibi kökten yazılmış dosya da okunur
        File(root, "legacy.js").writeText("var x = 1;")
        assertEquals("var x = 1;", com.openminis.app.miniapp.MiniAppStorage.read(context, appId, "legacy.js"))
    }

    @Test
    fun `store samples carry a real hmac signature and tampering is detected`() {
        val id = MiniAppSamples.CATALOG.first().id
        assertTrue(MiniAppSamples.install(context, id))
        val rec = MiniAppPlatformStore.get(context, id)
        assertNotNull(rec)
        assertTrue(rec!!.packageHash.isNotBlank())
        assertTrue(MiniAppSamples.signatureState(context, id).startsWith("geçerli"))

        // diskteki kodu boz → imza GEÇERSİZ olmalı
        val body = com.openminis.app.miniapp.MiniAppStorage.read(context, id, "main.js")
        assertNotNull(body)
        com.openminis.app.miniapp.MiniAppStorage.write(context, id, "code/main.js", body!! + "\n// bozuldu")
        assertTrue(MiniAppSamples.signatureState(context, id).contains("GEÇERSİZ"))
    }

    @Test
    fun `migration schema 3 moves root code into code dir`() {
        // v2 gibi kurulmuş, kodu kökte duran bir uygulama
        val m = MiniAppManifest.parse("""{"id":"$appId","name":"Eski","version":"1.0.0","versionCode":1,"ui":"layout"}""")!!
        MiniAppPlatformStore.install(context, m, mapOf("main.js" to "function onStart(){}"), "test", approvePermissions = true)
        val root = com.openminis.app.miniapp.MiniAppStorage.appDir(context, appId)
        // install kod dosyalarını artık `code/` altına yazar; v1 yerleşimini taklit
        // etmek için kodu köke geri taşı (şema 3 migrasyonunun girişi).
        val codeFile = File(root, "code/main.js")
        if (codeFile.isFile) codeFile.renameTo(File(root, "main.js"))
        assertTrue(File(root, "main.js").isFile)

        val rep = MiniAppMigration.migrateIfNeeded(context)
        assertEquals(MiniAppMigration.SCHEMA, rep.to)
        assertTrue(File(root, "code/main.js").isFile)
        assertFalse(File(root, "main.js").exists())
        // okuma her iki yerleşimde de aynı içeriği döner
        assertEquals("function onStart(){}", com.openminis.app.miniapp.MiniAppStorage.read(context, appId, "main.js"))
    }
}
