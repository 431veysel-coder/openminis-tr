package com.openminis.app.miniapp.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.openminis.app.desktop.DesktopAccessController
import com.openminis.app.desktop.DesktopEvents
import com.openminis.app.desktop.DesktopPrefs
import com.openminis.app.miniapp.MiniAppStorage
import com.openminis.app.tools.MiniAppPlatformTool
import org.json.JSONObject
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
                    val out = if (e.name.endsWith("main.js")) bytes + "\n// evil".toByteArray() else bytes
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
    fun `i18n translates and localizes layout text`() {
        val m = MiniAppManifest.parse(manifestJson())!!
        val withLang = MiniAppI18n.withI18n(m, mapOf(
            "en" to mapOf("hello" to "Hello", "add" to "Add"),
            "tr" to mapOf("hello" to "Merhaba"),
        ))
        assertTrue(withLang.validate().isEmpty())
        MiniAppPlatformStore.install(context, withLang, mapOf("main.js" to ""), "test")
        // cihaz dili tr/en olabilir; iki durumda da beklenen değer döner
        val h = MiniAppI18n.translate(context, "test.app", "hello")
        assertTrue(h == "Merhaba" || h == "Hello")
        assertEquals("Add", MiniAppI18n.translate(context, "test.app", "add"))
        assertEquals("yok", MiniAppI18n.translate(context, "test.app", "missing", "yok"))
        val layout = JSONObject("""{"title":"@hello","body":[{"type":"button","id":"b","label":"@add"}]}""")
        val loc = MiniAppI18n.localizeJson(context, "test.app", layout)
        assertTrue(loc.getString("title") != "@hello")
        assertEquals("Add", loc.getJSONArray("body").getJSONObject(0).getString("label"))
    }

    @Test
    fun `background scheduler starts stops and enforces permission`() {
        MiniAppPlatformStore.install(context, MiniAppManifest.parse(manifestJson())!!, mapOf("main.js" to ""), "test")
        MiniAppBackgroundScheduler.resetForTest(context)
        assertEquals(0, MiniAppBackgroundScheduler.intervalMinutes(context, "test.app"))
        val denied = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "background.start", """{"minutes":15}"""))
        assertFalse(denied.getBoolean("ok"))
        MiniAppPermissionStore.grant(context, "test.app", listOf("background"))
        val ok = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "background.start", """{"minutes":15}"""))
        assertTrue(ok.getBoolean("ok"))
        assertEquals(15, MiniAppBackgroundScheduler.intervalMinutes(context, "test.app"))
        MiniAppBackgroundScheduler.stop(context, "test.app")
        assertEquals(0, MiniAppBackgroundScheduler.intervalMinutes(context, "test.app"))
    }

    @Test
    fun `background tick runs onBackground hook and data bundle round trips`() {
        val main = """
var n = 0;
function onBackground(){ var cur = parseInt(minis.storage.get('bg') || '0', 10); minis.storage.set('bg', String(cur + 1)); }
"""
        val m = MiniAppManifest.parse("""{"id":"bg.tick","name":"BG","ui":"layout","permissions":["storage","background","ui.layout"],"background":true}""")!!
        MiniAppPlatformStore.install(context, m, mapOf("main.js" to main), "test", approvePermissions = true)
        MiniAppRuntimeHost.runBackgroundTick(context, "bg.tick")
        val got = JSONObject(MiniAppBridgeV2.dispatch(context, "bg.tick", "storage.get", """{"key":"bg"}"""))
        assertEquals("1", got.getJSONObject("data").getString("value"))

        MiniAppBridgeV2.dispatch(context, "bg.tick", "files.write", """{"path":"data/not.txt","body":"kalıcı"}""")
        MiniAppPermissionStore.grant(context, "bg.tick", listOf("files.read", "files.write"))
        MiniAppBridgeV2.dispatch(context, "bg.tick", "files.write", """{"path":"data/not.txt","body":"kalıcı"}""")
        val bundle = MiniAppBackgroundRuntime.exportData(context, "bg.tick")
        assertEquals("kalıcı", bundle.getJSONObject("files").getString("data/not.txt"))
        MiniAppPlatformStore.clearData(context, "bg.tick")
        assertTrue(MiniAppBackgroundRuntime.importData(context, "bg.tick", bundle) >= 1)
        assertTrue(JSONObject(MiniAppBridgeV2.dispatch(context, "bg.tick", "files.exists", """{"path":"data/not.txt"}"""))
            .getJSONObject("data").getBoolean("exists"))
    }

    @Test
    fun `net abort registry and widget store refresh`() {
        val netManifest = MiniAppManifest.parse("""{"id":"test.app","name":"Test","version":"1.0.0","versionCode":1,"ui":"layout","permissions":["storage","ui.layout","net.http","widget"],"allowedHosts":["api.open-meteo.com"]}""")!!
        MiniAppPlatformStore.install(context, netManifest, mapOf("main.js" to ""), "test", approvePermissions = true)
        val r = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "net.abort", """{"id":"yok"}"""))
        assertTrue(r.getBoolean("ok"))
        assertFalse(r.getJSONObject("data").getBoolean("aborted"))
        val net = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "net.fetch", """{"url":"http://example.com"}"""))
        assertFalse(net.getBoolean("ok"))
        assertTrue(net.getString("error").contains("https"))
        val host = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "net.fetch", """{"url":"https://example.org/x"}"""))
        assertFalse(host.getBoolean("ok"))
        assertTrue(host.getString("error").contains("host"))

        val w = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "widget.set", """{"title":"Notlar","text":"3 not"}"""))
        assertTrue(w.getBoolean("ok"))
        val stored = MiniAppWidgetStore.get(context, "test.app")
        assertEquals("3 not", stored?.getString("text"))
        assertEquals("test.app", context.getSharedPreferences("miniapp_widgets", Context.MODE_PRIVATE).getString("__latest", null))
    }

    @Test
    fun `crash restarts once then stops at crash loop and reports error`() {
        val m = MiniAppManifest.parse("""{"id":"crash.app","name":"Crash","ui":"layout","permissions":["storage","ui.layout"]}""")!!
        MiniAppPlatformStore.install(context, m, mapOf("main.js" to "throw new Error('bozuk kod');"), "test", approvePermissions = true)
        // 1. açılış: ilk deneme çöker, otomatik yeniden deneme de çöker → null + anlamlı hata
        assertNull(MiniAppRuntimeHost.open(context, "crash.app"))
        val err = MiniAppRuntimeHost.lastOpenError("crash.app")
        assertNotNull(err)
        assertTrue(err!!.contains("bozuk kod") || err.contains("yüklenemedi"))
        // 3. çökmeden sonra döngü koruması devreye girer
        assertNull(MiniAppRuntimeHost.open(context, "crash.app"))
        assertNull(MiniAppRuntimeHost.restart(context, "crash.app"))
        assertTrue(MiniAppRuntimeHost.lastOpenError("crash.app")!!.contains("çökme döngüsü") ||
            MiniAppAudit.recentCrashCount(context, "crash.app") >= MiniAppRuntimeHost.CRASH_LOOP_THRESHOLD)

        // düzeltilmiş kod: yeniden başlatma başarılı olur
        // v2 yerleşimi: okuma `code/` önce bakar → düzeltilmiş kod oraya yazılır
        MiniAppStorage.write(context, "crash.app", "code/main.js", "function onStart(){ minis.ui.setLayout({title:'OK', body:[]}); }")
        val host = MiniAppRuntimeHost.restart(context, "crash.app")
        assertNotNull(host)
        assertNotNull(MiniAppLayoutStore.get("crash.app"))
        MiniAppRuntimeHost.close(context, "crash.app")
    }

    @Test
    fun `permissions has, theme variables and timer api are guarded`() {
        MiniAppPlatformStore.install(context, MiniAppManifest.parse(manifestJson())!!, mapOf("main.js" to ""), "test", approvePermissions = true)
        val has = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "permissions.has", """{"key":"storage"}"""))
        assertTrue(has.getJSONObject("data").getBoolean("granted"))
        val no = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "permissions.has", """{"key":"device.camera"}"""))
        assertFalse(no.getJSONObject("data").getBoolean("granted"))

        val theme = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "ui.theme", "{}"))
        val tdata = theme.getJSONObject("data")
        assertTrue(tdata.getString("mode") == "dark" || tdata.getString("mode") == "light")
        assertTrue(tdata.getJSONObject("colors").getString("primary").startsWith("#"))
        assertTrue(tdata.getJSONObject("radius").getInt("md") > 0)

        val after = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "timer.after", """{"id":"t1","ms":50}"""))
        assertTrue(after.getBoolean("ok"))
        assertEquals("t1", after.getJSONObject("data").getString("scheduled"))
        val listed = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "timer.list", "{}"))
        assertEquals(1, listed.getJSONObject("data").getJSONArray("timers").length())
        val cancelled = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "timer.cancel", """{"id":"t1"}"""))
        assertTrue(cancelled.getJSONObject("data").getBoolean("cancelled"))

        val every = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "timer.every", """{"id":"i1","ms":100}"""))
        assertTrue(every.getBoolean("ok"))
        // en az 5 sn'ye yükseltilir
        val timers = JSONObject(MiniAppBridgeV2.dispatch(context, "test.app", "timer.list", "{}"))
            .getJSONObject("data").getJSONArray("timers")
        assertEquals(5000L, timers.getJSONObject(0).getLong("everyMs"))
        MiniAppTimerScheduler.resetForTest()
    }

    @Test
    fun `layout accepts animate and rejects runaway depth`() {
        val (ok, err) = MiniAppLayout.parse("""{"title":"x","body":[{"type":"card","animate":"fade","children":[{"type":"button","id":"b","label":"A"}]}]}""")
        assertNotNull(ok); assertTrue(err == null)
        val nested = StringBuilder("""{"title":"x","body":[""")
        repeat(15) { nested.append("""{"type":"column","children":[""") }
        nested.append("""{"type":"text","text":"x"}""")
        repeat(15) { nested.append("]}") }
        nested.append("]}")
        val (bad, derr) = MiniAppLayout.parse(nested.toString())
        assertTrue(bad == null && derr != null)
    }

    @Test
    fun `url install refuses non https and local hosts`() {
        val r1 = MiniAppPackage.installFromUrl(context, "http://example.com/a.mpkg")
        assertTrue(r1.error.orEmpty().contains("https"))
        val r2 = MiniAppPackage.installFromUrl(context, "https://localhost/a.mpkg")
        assertTrue(r2.error.orEmpty().contains("host"))
        val r3 = MiniAppPackage.installFromUrl(context, "https://127.0.0.1/a.mpkg")
        assertTrue(r3.error.orEmpty().contains("host"))
    }

    @Test
    fun `sandbox isolation between two apps`() {
        MiniAppPlatformStore.install(context, MiniAppManifest.parse(manifestJson())!!, mapOf("main.js" to ""), "test", approvePermissions = true)
        val other = MiniAppManifest.parse("""{"id":"other.app","name":"Other","ui":"layout","permissions":["storage","ui.layout","files.read","files.write"]}""")!!
        MiniAppPlatformStore.install(context, other, mapOf("main.js" to ""), "test", approvePermissions = true)
        MiniAppBridgeV2.dispatch(context, "test.app", "storage.set", """{"key":"secret","value":"a"}""")
        val otherKv = JSONObject(MiniAppBridgeV2.dispatch(context, "other.app", "storage.get", """{"key":"secret"}"""))
        assertTrue(otherKv.getJSONObject("data").isNull("value"))
        MiniAppBridgeV2.dispatch(context, "test.app", "files.write", """{"path":"data/x.txt","body":"gizli"}""")
        MiniAppPermissionStore.grant(context, "test.app", listOf("files.write"))
        MiniAppBridgeV2.dispatch(context, "test.app", "files.write", """{"path":"data/x.txt","body":"gizli"}""")
        val leak = JSONObject(MiniAppBridgeV2.dispatch(context, "other.app", "files.read", """{"path":"../test.app/data/x.txt"}"""))
        assertFalse(leak.getBoolean("ok"))
        // uygulamanın kendi klasörü dışına absolut yolla da çıkamaz
        val abs = JSONObject(MiniAppBridgeV2.dispatch(context, "other.app", "files.read", """{"path":"/etc/hosts"}"""))
        assertFalse(abs.getBoolean("ok"))
    }

    @Test
    fun `background triggers validate and dispatch to eligible apps only`() {
        val m = MiniAppManifest.parse("""{"id":"trig.app","name":"T","ui":"layout","background":true,"backgroundTriggers":["screen.on","power.connected"],"permissions":["storage","background","ui.layout"]}""")!!
        assertTrue(m.validate().isEmpty())
        val bad = MiniAppManifest.parse("""{"id":"trig.bad","name":"T","ui":"layout","background":true,"backgroundTriggers":["teleport"],"permissions":["storage","background","ui.layout"]}""")!!
        assertTrue(bad.validate().any { it.contains("bilinmeyen arka plan tetikleyicisi") })
        val noBg = MiniAppManifest.parse("""{"id":"trig.nobg","name":"T","ui":"layout","backgroundTriggers":["screen.on"],"permissions":["storage","ui.layout"]}""")!!
        assertTrue(noBg.validate().any { it.contains("background=true") })

        val main = """
var hits = 0;
function onBackground(t){ minis.storage.set('hit', String((parseInt(minis.storage.get('hit') || '0', 10)) + 1)); minis.storage.set('lastTrigger', String(t)); }
"""
        MiniAppPlatformStore.install(context, m, mapOf("main.js" to main), "test", approvePermissions = false)
        MiniAppPermissionStore.grant(context, "trig.app", listOf("storage"))
        MiniAppTriggerRegistry.dispatch(context, "screen.on")
        // izin yok → tetiklenmez
        assertTrue(JSONObject(MiniAppBridgeV2.dispatch(context, "trig.app", "storage.get", """{"key":"hit"}""")).getJSONObject("data").isNull("value"))
        MiniAppPermissionStore.grant(context, "trig.app", listOf("background"))
        MiniAppTriggerRegistry.dispatch(context, "screen.on")
        val hit = JSONObject(MiniAppBridgeV2.dispatch(context, "trig.app", "storage.get", """{"key":"hit"}""")).getJSONObject("data").getString("value")
        assertEquals("1", hit)
        val last = JSONObject(MiniAppBridgeV2.dispatch(context, "trig.app", "storage.get", """{"key":"lastTrigger"}""")).getJSONObject("data").getString("value")
        assertEquals("screen.on", last)
        MiniAppTriggerRegistry.dispatch(context, "screen.off") // listede yok → tetiklenmez
        assertEquals("1", JSONObject(MiniAppBridgeV2.dispatch(context, "trig.app", "storage.get", """{"key":"hit"}""")).getJSONObject("data").getString("value"))
    }

    @Test
    fun `media ops enforce permissions and safe paths`() {
        val m = MiniAppManifest.parse("""{"id":"media.app","name":"M","ui":"layout","permissions":["storage","ui.layout","device.record","device.audio","device.photos"]}""")!!
        MiniAppPlatformStore.install(context, m, mapOf("main.js" to ""), "test", approvePermissions = false)
        // izin yok → red
        val denied = JSONObject(MiniAppBridgeV2.dispatch(context, "media.app", "device.call", """{"op":"photos"}"""))
        assertFalse(denied.getBoolean("ok"))
        assertTrue(denied.getString("error").contains("izin reddedildi"))
        MiniAppPermissionStore.grant(context, "media.app", listOf("device.audio", "device.photos"))
        // audio.play yol kaçışı engelli
        val badPath = JSONObject(MiniAppBridgeV2.dispatch(context, "media.app", "device.call", """{"op":"audio.play","path":"../gizli.mp3"}"""))
        assertFalse(badPath.getBoolean("ok"))
        val missing = JSONObject(MiniAppBridgeV2.dispatch(context, "media.app", "device.call", """{"op":"audio.play","path":"data/yok.mp3"}"""))
        assertFalse(missing.getBoolean("ok"))
        // photos: izinli, sistem izni olmasa da hata yerine boş liste/ret döner
        val photos = JSONObject(MiniAppBridgeV2.dispatch(context, "media.app", "device.call", """{"op":"photos","limit":3}"""))
        assertTrue(photos.has("ok"))
    }

    @Test
    fun `widget binding per widget id and stale crash marker recovery`() {
        MiniAppWidgetStore.set(context, "a.app", "A", "a metni")
        com.openminis.app.widget.MiniappWidgetProvider.bind(context, 77, "a.app")
        assertEquals("a.app", com.openminis.app.widget.MiniappWidgetProvider.boundApp(context, 77))
        com.openminis.app.widget.MiniappWidgetProvider.bind(context, 77, null)
        assertNull(com.openminis.app.widget.MiniappWidgetProvider.boundApp(context, 77))

        // süreç ölümü: açık kalan işaret dosyası sonraki açılışta çökme olarak raporlanır
        val m = MiniAppManifest.parse(manifestJson())!!
        MiniAppPlatformStore.install(context, m, mapOf("main.js" to "function onStart(){}"), "test", approvePermissions = true)
        val marker = File(File(context.filesDir, "miniapp_platform"), "test.app.running")
        marker.parentFile?.mkdirs(); marker.writeText("1")
        MiniAppRuntimeHost.recoverCrashedSessions(context)
        assertTrue(MiniAppAudit.recent(context, "test.app").any { it.kind == "crash" && it.detail.contains("süreç ölümü") })
        assertFalse(marker.exists())
    }

    @Test
    fun `api catalog documents every dispatchable method`() {
        assertTrue(MiniAppApiCatalog.apis.size >= 25)
        val doc = MiniAppApiCatalog.markdown()
        assertTrue(doc.contains("storage.set") && doc.contains("net.fetch") && doc.contains("ui.patch"))
        assertTrue(doc.contains("net.abort") && doc.contains("i18n.t") && doc.contains("background.start"))
        assertTrue(doc.contains("permissions.has") && doc.contains("ui.theme") && doc.contains("timer.after") && doc.contains("timer.every"))
        assertTrue(doc.contains("record.start") && doc.contains("photos"))
        assertEquals("device.clipboard", MiniAppApiCatalog.permissionFor("device.call", mapOf("op" to "clipboard.get")))
    }
    @Test
    fun `quota validates, overrides defaults and is enforced with chunked reads`() {
        val bad = MiniAppManifest.parse("""{"id":"q.bad","name":"Q","quota":{"storageKB":10}}""")!!
        assertTrue(bad.validate().any { it.contains("quota.storageKB") })
        val unknown = MiniAppManifest.parse("""{"id":"q.unk","name":"Q","quota":{"nope":1}}""")!!
        assertTrue(unknown.validate().any { it.contains("bilinmeyen alan") })

        val big = MiniAppManifest.parse("""{"id":"q.big","name":"Q","ui":"layout","permissions":["storage","ui.layout","files.read","files.write"],"quota":{"storageKB":4096,"fileKB":1024,"netKB":4096,"totalKB":16384,"keys":2000}}""")!!
        assertTrue(big.validate().isEmpty())
        assertEquals(1024, big.quota.fileKB)
        assertFalse(big.quota.isDefault())
        // JSON gidiş-dönüş
        val round = MiniAppManifest.parse(big.toJson())
        assertEquals(big.quota, round.quota)

        MiniAppPlatformStore.install(context, big, mapOf("main.js" to ""), "test", approvePermissions = true)
        assertEquals(1024, MiniAppQuota.of(context, "q.big").fileKB)
        // 64KB değer artık kabul (varsayılan 256KB storage kotası içinde), 4MB değer red
        val okKv = JSONObject(MiniAppBridgeV2.dispatch(context, "q.big", "storage.set", """{"key":"k","value":"${"a".repeat(70_000)}"}"""))
        assertTrue(okKv.getBoolean("ok"))
        val tooBig = JSONObject(MiniAppBridgeV2.dispatch(context, "q.big", "storage.set", """{"key":"k2","value":"${"a".repeat(4096 * 1024 + 1)}"}"""))
        assertFalse(tooBig.getBoolean("ok"))
        assertTrue(tooBig.getString("error").contains("kota"))

        // dosya kotası: 1024KB üstü tek yazım red, parça yazım + parça okuma çalışır
        val over = JSONObject(MiniAppBridgeV2.dispatch(context, "q.big", "files.write", """{"path":"data/big.txt","body":"${"x".repeat(1024 * 1024 + 1)}"}"""))
        assertFalse(over.getBoolean("ok"))
        val app = JSONObject(MiniAppBridgeV2.dispatch(context, "q.big", "files.append", """{"path":"data/big.txt","chunk":"abcde"}"""))
        assertTrue(app.getBoolean("ok"))
        MiniAppBridgeV2.dispatch(context, "q.big", "files.append", """{"path":"data/big.txt","chunk":"fghij"}""")
        // bayt ölçüsü: çok baytlı UTF-8 karakter 2 bayt sayılır
        MiniAppBridgeV2.dispatch(context, "q.big", "files.append", """{"path":"data/big.txt","chunk":"ü"}""")
        val size = JSONObject(MiniAppBridgeV2.dispatch(context, "q.big", "files.size", """{"path":"data/big.txt"}"""))
        assertEquals(12L, size.getJSONObject("data").getLong("bytes"))
        val chunk = JSONObject(MiniAppBridgeV2.dispatch(context, "q.big", "files.readChunk", """{"path":"data/big.txt","offset":0,"size":5}"""))
        assertEquals("abcde", chunk.getJSONObject("data").getString("chunk"))
        assertFalse(chunk.getJSONObject("data").getBoolean("eof"))
        val chunk2 = JSONObject(MiniAppBridgeV2.dispatch(context, "q.big", "files.readChunk", """{"path":"data/big.txt","offset":5,"size":5}"""))
        assertEquals("fghij", chunk2.getJSONObject("data").getString("chunk"))
        assertFalse(chunk2.getJSONObject("data").getBoolean("eof"))
        val chunk3 = JSONObject(MiniAppBridgeV2.dispatch(context, "q.big", "files.readChunk", """{"path":"data/big.txt","offset":10,"size":10}"""))
        assertTrue(chunk3.getJSONObject("data").getBoolean("eof"))
        assertEquals(12L, chunk3.getJSONObject("data").getLong("nextOffset"))
        // readChunk yol kaçışı red
        val esc = JSONObject(MiniAppBridgeV2.dispatch(context, "q.big", "files.readChunk", """{"path":"../x","offset":0,"size":10}"""))
        assertFalse(esc.getBoolean("ok"))
    }

    @Test
    fun `production lists build artifacts and linux apps`() {
        val builds = File(context.filesDir, "shared/builds").apply { mkdirs() }
        File(builds, "app-release.apk").writeBytes(ByteArray(2048))
        File(builds, "nested").mkdirs()
        File(builds, "nested/tool.zip").writeBytes(ByteArray(10))
        val list = MiniAppProduction.listBuilds(context)
        assertTrue(list.any { it.name == "app-release.apk" && it.kind == "APK" })
        assertTrue(list.any { it.relPath == "nested/tool.zip" && it.kind == "Arşiv" })
        assertEquals(null, MiniAppProduction.buildFile(context, "../escape"))
        assertNotNull(MiniAppProduction.buildFile(context, "app-release.apk"))

        val linux = File(context.filesDir, "shared/linux-apps").apply { mkdirs() }
        val hello = File(linux, "hello").apply { mkdirs() }
        File(hello, "app.json").writeText("""{"name":"Merhaba","desc":"test","icon":"terminal"}""")
        File(hello, "run.sh").writeText("echo hi")
        File(linux, "broken").mkdirs() // app.json yok → klasör adından türetilir
        val apps = MiniAppProduction.listLinuxApps(context)
        val h = apps.first { it.id == "hello" }
        assertEquals("Merhaba", h.name)
        assertEquals("bash /var/minis/shared/linux-apps/hello/run.sh", h.command)
        assertTrue(apps.any { it.id == "broken" && it.name == "broken" })
        assertEquals("2 KB", MiniAppProduction.formatBytes(2048))
    }

    @Test
    fun `desktop access toggles are hybrid-gated and events mirror only when enabled`() {
        DesktopPrefs.resetForTest(context)
        DesktopEvents.resetForTest(context)
        assertFalse(DesktopPrefs.aiView(context))
        assertFalse(DesktopPrefs.aiControl(context))
        DesktopPrefs.setAiControl(context, true)
        assertTrue(DesktopPrefs.aiView(context)) // kontrol görmeden olmaz
        assertTrue(DesktopPrefs.aiControl(context))
        // global canlı ekran kapısı kapalıyken efektif görme kapalı
        com.openminis.app.screenuse.live.LiveInterventionPrefs.setEnabled(context, false)
        assertFalse(DesktopAccessController.canAiView(context))
        com.openminis.app.screenuse.live.LiveInterventionPrefs.setEnabled(context, true)
        assertTrue(DesktopAccessController.canAiView(context))
        assertTrue(DesktopAccessController.canAiControl(context))
        DesktopPrefs.setAiView(context, false)
        assertFalse(DesktopPrefs.aiControl(context)) // görme kapanınca kontrol de kapanır

        DesktopEvents.push(context, "olay bir")
        assertEquals(1, DesktopEvents.events.value.size)
        DesktopPrefs.setMirror(context, false)
        DesktopEvents.push(context, "olay iki")
        assertEquals(1, DesktopEvents.events.value.size)
        DesktopPrefs.setMirror(context, true)
        DesktopEvents.push(context, "olay üç")
        assertEquals(2, DesktopEvents.events.value.size)
        DesktopPrefs.resetForTest(context)
        DesktopEvents.resetForTest(context)
    }

    @Test
    fun `deep links route apps, desktop, production and miniapp shortcuts`() {
        fun parse(link: String) = com.openminis.app.deeplink.DeepLinkHandler.parse(android.net.Uri.parse(link))
        val apps = parse("minis://apps") as com.openminis.app.deeplink.DeepLinkAction.OpenSettingsScreen
        assertEquals(com.openminis.app.navigation.Routes.MINIAPP_HUB, apps.route)
        val desktop = parse("minis://desktop") as com.openminis.app.deeplink.DeepLinkAction.OpenSettingsScreen
        assertEquals(com.openminis.app.navigation.Routes.DESKTOP, desktop.route)
        val prod = parse("minis://production") as com.openminis.app.deeplink.DeepLinkAction.OpenSettingsScreen
        // [FIX-miniapp-single-entry] "Üret" ayrı ekran değil: tek giriş Hub (sekmelerinden biri)
        assertEquals(com.openminis.app.navigation.Routes.MINIAPP_HUB, prod.route)
        val app = parse("minis://miniapp/sample-notes") as com.openminis.app.deeplink.DeepLinkAction.OpenSettingsScreen
        assertEquals(com.openminis.app.navigation.Routes.miniAppViewer("sample-notes"), app.route)
        val linux = parse("minis://linuxapp/hello") as com.openminis.app.deeplink.DeepLinkAction.OpenTerminal
        assertTrue(linux.initCommand.orEmpty().contains("run.sh"))
        val hub = parse("minis://miniapp") as com.openminis.app.deeplink.DeepLinkAction.OpenSettingsScreen
        assertEquals(com.openminis.app.navigation.Routes.MINIAPP_HUB, hub.route)
    }

    @Test
    fun `desktop windows open dedup move clamp minimize focus and close`() {
        val store = com.openminis.app.desktop.DesktopWindowStore
        store.resetForTest()
        assertEquals(null, store.open("bogus", "x", "X"))
        val w1 = store.open("miniapp", "sample-notes", "Notlar")
        assertNotNull(w1)
        val again = store.open("miniapp", "sample-notes", "Notlar")
        assertEquals(1, store.windows.value.size) // aynı tür+hedef tek örnek
        assertTrue(again!!.z >= w1!!.z)
        store.open("terminal", "", "Terminal")
        store.open("linux", "hello", "Merhaba")
        assertEquals(3, store.windows.value.size)
        // sürükleme + kenar kırpma
        assertTrue(store.move("miniapp:sample-notes", 5f, 5f))
        val moved = store.windows.value.first { it.id == "miniapp:sample-notes" }
        assertEquals(1f - moved.w, moved.x, 0.0001f)
        assertEquals(1f - moved.h, moved.y, 0.0001f)
        assertTrue(store.move("miniapp:sample-notes", -10f, -10f))
        val back = store.windows.value.first { it.id == "miniapp:sample-notes" }
        assertEquals(0f, back.x, 0.0001f)
        // küçült / öne al / kapat
        assertTrue(store.minimize("terminal:_", true))
        assertNotNull(store.top())
        assertTrue(store.windows.value.first { it.id == "terminal:_" }.minimized)
        assertTrue(store.focus("terminal:_"))
        assertFalse(store.windows.value.first { it.id == "terminal:_" }.minimized)
        assertTrue(store.close("linux:hello"))
        assertFalse(store.close("linux:hello"))
        store.closeAll()
        assertTrue(store.windows.value.isEmpty())
        // kapasite: en fazla MAX_WINDOWS, yeni açılan en arkadakini düşürür
        for (i in 0 until 9) store.open("miniapp", "app$i", "A$i")
        assertEquals(com.openminis.app.desktop.DesktopWindowStore.MAX_WINDOWS, store.windows.value.size)
        store.resetForTest()
    }

    @Test
    fun `desktop window router resolves targets and rejects unsafe ids`() {
        val r = com.openminis.app.desktop.DesktopWindowRouter
        assertTrue(r.resolve("miniapp", "", "x") == null)
        val mini = r.resolve("miniapp", "sample-notes", "Notlar")!!
        assertEquals(com.openminis.app.navigation.Routes.miniAppViewer("sample-notes"), mini.route)
        val linux = r.resolve("linux", "../etc", "x")!!
        assertTrue(linux.command!!.contains("linux-apps/etc/run.sh"))
        assertFalse(linux.command!!.contains(".."))
        assertEquals(null, r.resolve("linux", "..", "x"))
        assertTrue(r.resolve("linux", "", "x") == null)
        assertTrue(r.resolve("chat", "", "")!!.route != null)
        assertEquals(com.openminis.app.navigation.Routes.MINIAPP_HUB, r.resolve("apps", "", "")!!.route)
        assertEquals(com.openminis.app.navigation.Routes.MINIAPP_HUB, r.resolve("production", "", "")!!.route)
        assertEquals(null, r.resolve("bogus", "", ""))
    }

    @Test
    fun `ai window control is denied unless ai view and control and live gate are on`() {
        DesktopPrefs.resetForTest(context)
        com.openminis.app.screenuse.live.LiveInterventionPrefs.setEnabled(context, false)
        val off = MiniAppPlatformTool.execute("""{"action":"desktop","op":"open","kind":"terminal"}""", context)
        assertFalse(off.success)
        assertTrue(off.output.contains("kapalı") || off.output.contains("izin"))
        // dinleme (list) izinsiz de çalışır
        val list = MiniAppPlatformTool.execute("""{"action":"desktop","op":"list"}""", context)
        assertTrue(list.success)
        // tüm kapılar açılınca aç/kapat çalışır
        DesktopPrefs.setAiControl(context, true)
        com.openminis.app.screenuse.live.LiveInterventionPrefs.setEnabled(context, true)
        com.openminis.app.desktop.DesktopWindowStore.resetForTest()
        val open = MiniAppPlatformTool.execute("""{"action":"desktop","op":"open","kind":"terminal"}""", context)
        assertTrue(open.success)
        assertEquals(1, com.openminis.app.desktop.DesktopWindowStore.windows.value.size)
        val close = MiniAppPlatformTool.execute("""{"action":"desktop","op":"close","kind":"terminal"}""", context)
        assertTrue(close.success)
        assertTrue(com.openminis.app.desktop.DesktopWindowStore.windows.value.isEmpty())
        DesktopPrefs.resetForTest(context)
        com.openminis.app.screenuse.live.LiveInterventionPrefs.setEnabled(context, false)
        com.openminis.app.desktop.DesktopWindowStore.resetForTest()
    }

}
