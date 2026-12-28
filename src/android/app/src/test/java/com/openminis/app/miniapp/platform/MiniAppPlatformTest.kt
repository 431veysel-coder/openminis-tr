package com.openminis.app.miniapp.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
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
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * [T-miniapp-platform] Sözleşme testleri: manifest doğrulama, izin denetimi,
 * köprü v2, paket imza/bütünlük, örnek uygulamaların headless testleri.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MiniAppPlatformTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "miniapps").deleteRecursively()
        File(context.filesDir, "miniapp_platform").deleteRecursively()
        File(context.filesDir, "miniapp_logs").deleteRecursively()
        File(context.filesDir, "miniapp_metrics.json").delete()
        context.getSharedPreferences("miniapp_permissions", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("miniapp_pkg_secret", Context.MODE_PRIVATE).edit().clear().commit()
        MiniAppPlatformStore.resetForTest()
        MiniAppEventBus.resetForTest()
        MiniAppLayoutStore.resetForTest()
    }

    @After
    fun tearDown() {
        MiniAppPlatformStore.resetForTest()
    }

    private fun manifestJson(extra: String = ""): String =
        """{"id":"test.app","name":"Test","version":"1.0.0","versionCode":1,"ui":"layout","permissions":["storage","ui.layout"]$extra}"""

    @Test
    fun `manifest rejects unknown permission and bad id`() {
        val bad = MiniAppManifest.parse("""{"id":"Bad ID","name":"x","permissions":["root.shell"]}""")!!
        val errs = bad.validate()
        assertTrue(errs.any { it.contains("id geçersiz") })
        assertTrue(errs.any { it.contains("bilinmeyen izin") })
        val good = MiniAppManifest.parse(manifestJson())!!
        assertTrue(good.validate().isEmpty())
    }

    @Test
    fun `background flag requires background permission`() {
        val m = MiniAppManifest.parse("""{"id":"bg.app","name":"BG","background":true}""")!!
        assertTrue(m.validate().any { it.contains("background") })
        val ok = MiniAppManifest.parse("""{"id":"bg.app","name":"BG","background":true,"permissions":["background"]}""")!!
        assertTrue(ok.validate().isEmpty())
    }

    @Test
    fun `bridge v2 denies call without permission and allows after grant`() {
        MiniAppPlatformStore.install(context, MiniAppManifest.parse(manifestJson())!!, mapOf("main.js" to ""), "test")
        val denied = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "storage.set", """{"key":"a","value":"1"}"""))
        assertFalse(denied.getBoolean("ok"))
        assertTrue(denied.getString("error").contains("izin reddedildi"))
        assertTrue(MiniAppAudit.recent(context, "test.app").any { it.denied })

        MiniAppPermissionStore.grant(context, "test.app", listOf("storage"))
        val ok = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "storage.set", """{"key":"a","value":"1"}"""))
        assertTrue(ok.getBoolean("ok"))
        val got = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "storage.get", """{"key":"a"}"""))
        assertEquals("1", got.getJSONObject("data").getString("value"))
    }

    @Test
    fun `files stay inside app folder`() {
        MiniAppPlatformStore.install(context, MiniAppManifest.parse(manifestJson())!!, mapOf("main.js" to ""), "test")
        MiniAppPermissionStore.grant(context, "test.app", listOf("files.read", "files.write"))
        val esc = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "files.write", """{"path":"../escape.txt","body":"x"}"""))
        assertFalse(esc.getBoolean("ok"))
        val ok = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "files.write", """{"path":"data/a.txt","body":"merhaba"}"""))
        assertTrue(ok.getBoolean("ok"))
        assertTrue(JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "files.exists", """{"path":"data/a.txt"}"""))
            .getJSONObject("data").getBoolean("exists"))
    }

    @Test
    fun `layout validation rejects unknown component`() {
        val (o, err) = MiniAppLayout.parse("""{"title":"x","body":[{"type":"iframe"}]}""")
        assertTrue(o == null && err!!.contains("bilinmeyen"))
        val (o2, err2) = MiniAppLayout.parse("""{"title":"x","body":[{"type":"button","id":"b","label":"Tamam"}]}""")
        assertNotNull(o2); assertTrue(err2 == null)
    }

    @Test
    fun `all sample apps install and pass their own tests`() {
        assertTrue(MiniAppSamples.installAll(context) == MiniAppSamples.CATALOG.size)
        for (item in MiniAppSamples.CATALOG) {
            val r = MiniAppTestRunner.run(context, item.id)
            assertTrue("${item.id}: ${r.summary()}", r.ok)
            assertTrue("${item.id} test üretmeli", r.results.isNotEmpty())
        }
    }

    @Test
    fun `package export inspect and tamper detection`() {
        MiniAppSamples.install(context, "sample-counter")
        val pkg = MiniAppPackage.export(context, "sample-counter")
        assertTrue(pkg.isFile)
        val ins = MiniAppPackage.inspect(context, pkg)
        assertTrue(ins.error == null && ins.integrityOk && ins.signed && ins.signatureValid)
        assertEquals("sample-counter", ins.manifest?.id)

        // kurcalama: main.js'i değiştir, PACKAGE.json aynı kalsın
        val tampered = File(context.filesDir, "tampered.mpkg")
        ZipFile(pkg).use { zin ->
            ZipOutputStream(tampered.outputStream()).use { zout ->
                zin.entries().asSequence().forEach { e ->
                    val bytes = zin.getInputStream(zin.getEntry(e.name)).readBytes()
                    val out = if (e.name == "main.js") bytes + "\n// evil".toByteArray() else bytes
                    zout.putNextEntry(ZipEntry(e.name)); zout.write(out); zout.closeEntry()
                }
            }
        }
        val t = MiniAppPackage.inspect(context, tampered)
        assertFalse(t.integrityOk)
        val res = MiniAppPackage.install(context, tampered, "test")
        assertTrue(res.error.orEmpty().contains("bütünlük"))
    }

    @Test
    fun `signed package installs on same device and unsigned needs approval`() {
        MiniAppSamples.install(context, "sample-counter")
        val pkg = MiniAppPackage.export(context, "sample-counter")
        MiniAppPlatformStore.uninstall(context, "sample-counter")
        val r = MiniAppPackage.install(context, pkg, "import", approvePermissions = true)
        assertNotNull(r.record)
        assertTrue(MiniAppPermissionStore.isGranted(context, "sample-counter", "storage"))

        // imzasız paket (PACKAGE.json'dan sig kaldır)
        val unsigned = File(context.filesDir, "unsigned.mpkg")
        ZipFile(pkg).use { zin ->
            ZipOutputStream(unsigned.outputStream()).use { zout ->
                zin.entries().asSequence().forEach { e ->
                    val bytes = zin.getInputStream(zin.getEntry(e.name)).readBytes()
                    val out = if (e.name == "PACKAGE.json") {
                        val o = JSONObject(bytes.toString(Charsets.UTF_8)); o.remove("sig"); o.toString().toByteArray()
                    } else bytes
                    zout.putNextEntry(ZipEntry(e.name)); zout.write(out); zout.closeEntry()
                }
            }
        }
        val refused = MiniAppPackage.install(context, unsigned, "import")
        assertTrue(refused.error.orEmpty().contains("imzasız"))
        val allowed = MiniAppPackage.install(context, unsigned, "import", allowUnsigned = true)
        assertNotNull(allowed.record)
    }

    @Test
    fun `update preserves data and queues migration`() {
        val v1 = MiniAppManifest.parse(manifestJson())!!
        MiniAppPlatformStore.install(context, v1, mapOf("main.js" to ""), "test", approvePermissions = true)
        MiniAppBridgeV2.dispatch(context, "test.app", "storage.set", """{"key":"k","value":"v"}""")
        val v2 = MiniAppManifest.parse("""{"id":"test.app","name":"Test","version":"1.1.0","versionCode":2,"ui":"layout","permissions":["storage","ui.layout"],"migrations":{"2":"minis.storage.set('migrated','1');"}}""")!!
        MiniAppPlatformStore.update(context, v2, mapOf("main.js" to "// v2"), approvePermissions = true)
        val got = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "storage.get", """{"key":"k"}"""))
        assertEquals("v", got.getJSONObject("data").getString("value"))
        assertEquals(listOf(2 to "minis.storage.set('migrated','1');"), MiniAppPlatformStore.pendingMigrations(context, "test.app"))
    }

    @Test
    fun `templates validate and scaffold`() {
        for (tpl in listOf("layout", "web")) {
            val t = MiniAppTemplates.build("tpl.$tpl", "Şablon", template = tpl)
            assertTrue(t.manifest.validate().isEmpty())
            assertTrue(t.files.containsKey("main.js"))
            if (tpl == "web") assertTrue(t.files.containsKey("index.html"))
        }
        MiniAppTemplates.scaffold(context, "tpl.layout", "Şablon")
        val r = MiniAppTestRunner.run(context, "tpl.layout")
        assertTrue(r.summary(), r.ok)
    }

    @Test
    fun `api catalog documents every dispatchable method`() {
        assertTrue(MiniAppApiCatalog.apis.size >= 25)
        val doc = MiniAppApiCatalog.markdown()
        assertTrue(doc.contains("storage.set") && doc.contains("net.fetch") && doc.contains("ui.patch"))
        assertEquals("device.clipboard", MiniAppApiCatalog.permissionFor("device.call", mapOf("op" to "clipboard.get")))
    }
}
