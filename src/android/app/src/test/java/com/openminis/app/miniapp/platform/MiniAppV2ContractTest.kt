package com.openminis.app.miniapp.platform

import android.content.Context
import com.openminis.app.miniapp.MiniAppStorage
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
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
 * [T-miniapp-v2-contract] v2 sözleşme testleri:
 *  - manifest `settings` şeması + config/settings.json (app.settings.*)
 *  - sürüm snapshot + rollback
 *  - SecretMask desenleri
 *  - yeni köprü metotları (app.version, files.append/move/stat, cache.*, events.once, timer.cancelAll)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MiniAppV2ContractTest {

    private lateinit var context: Context
    private val appId = "v2.app"

    private val manifestJson =
        """{"id":"v2.app","name":"V2","version":"1.0.0","versionCode":1,"ui":"layout","permissions":["storage","ui.layout","files.read","files.write","config"],
           "settings":[
             {"key":"tema","type":"enum","values":["light","dark"],"default":"dark"},
             {"key":"satir","type":"int","min":1,"max":50,"default":10},
             {"key":"bildirim","type":"bool","default":"true"},
             {"key":"baslik","type":"string","maxLength":20,"default":"Notlar"}
           ]}"""

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "miniapps").deleteRecursively()
        File(context.filesDir, "miniapp_platform").deleteRecursively()
        context.getSharedPreferences("miniapp_permissions", Context.MODE_PRIVATE).edit().clear().commit()
        MiniAppPlatformStore.resetForTest()
        MiniAppEventBus.resetForTest()
        MiniAppLayoutStore.resetForTest()
        MiniAppPlatformStore.install(
            context, MiniAppManifest.parse(manifestJson)!!,
            mapOf("main.js" to "function onStart(){}", "manifest.json" to manifestJson), "test",
            approvePermissions = true,
        )
    }

    // ---- manifest settings ----

    @Test
    fun `manifest validates settings schema`() {
        val ok = MiniAppManifest.parse(manifestJson)!!
        assertTrue(ok.validate().toString(), ok.validate().isEmpty())
        assertEquals(4, ok.settings.size)

        val bad = MiniAppManifest.parse(
            """{"id":"bad.settings","name":"B","settings":[
                {"key":"a","type":"int","min":10,"max":1},
                {"key":"b","type":"enum","values":[]},
                {"key":"c","type":"sayi"},
                {"key":"a","type":"int"}
            ]}""",
        )!!
        val errs = bad.validate()
        assertTrue(errs.any { it.contains("aralığı geçersiz") })
        assertTrue(errs.any { it.contains("değer listesi boş") })
        assertTrue(errs.any { it.contains("ayar türü bilinmiyor") })
        assertTrue(errs.any { it.contains("anahtar tekrar ediyor") })
    }

    @Test
    fun `settings round trip through app settings bridge methods`() {
        val all = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "app.settings.get", "{}"))
        assertTrue(all.getBoolean("ok"))
        val values = all.getJSONObject("data").getJSONObject("values")
        assertEquals("dark", values.getString("tema"))
        assertEquals(10, values.getInt("satir"))
        assertEquals(true, values.getBoolean("bildirim"))

        val set = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "app.settings.set", """{"key":"satir","value":25}"""))
        assertTrue(set.getBoolean("ok"))
        val one = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "app.settings.get", """{"key":"satir"}"""))
        assertEquals(25, one.getJSONObject("data").getInt("value"))
        // kalıcı dosya
        assertTrue(File(MiniAppStorage.appDir(context, appId), "config/settings.json").isFile)

        val outOfRange = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "app.settings.set", """{"key":"satir","value":999}"""))
        assertFalse(outOfRange.getBoolean("ok"))
        assertTrue(outOfRange.getString("error").contains("aralık"))

        val badEnum = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "app.settings.set", """{"key":"tema","value":"mor"}"""))
        assertFalse(badEnum.getBoolean("ok"))
        assertTrue(badEnum.getString("error").contains("olmalı"))

        val unknown = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "app.settings.set", """{"key":"yok","value":1}"""))
        assertFalse(unknown.getBoolean("ok"))
        assertTrue(unknown.getString("error").contains("bilinmeyen ayar"))

        val long = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "app.settings.set", """{"key":"baslik","value":"${"x".repeat(30)}"}"""))
        assertFalse(long.getBoolean("ok"))
        assertTrue(long.getString("error").contains("çok uzun"))
    }

    @Test
    fun `settings require the config permission`() {
        MiniAppPlatformStore.uninstall(context, appId)
        val m = MiniAppManifest.parse(manifestJson.replace(",\"config\"", ""))!!
        MiniAppPlatformStore.install(context, m, mapOf("main.js" to ""), "test")
        val denied = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "app.settings.get", "{}"))
        assertFalse(denied.getBoolean("ok"))
        assertTrue(denied.getString("error").contains("izin reddedildi"))
        val deniedSet = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "app.settings.set", """{"key":"satir","value":5}"""))
        assertFalse(deniedSet.getBoolean("ok"))
    }

    // ---- versions ----

    @Test
    fun `update takes a snapshot and rollback restores the code but keeps data`() {
        MiniAppBridgeV2.dispatch(context, appId, "storage.set", """{"key":"k","value":"v"}""")
        val v2 = MiniAppManifest.parse(
            manifestJson.replace("\"version\":\"1.0.0\",\"versionCode\":1", "\"version\":\"1.1.0\",\"versionCode\":2"),
        )!!
        MiniAppPlatformStore.update(context, v2, mapOf("main.js" to "// v2 kod"), "test", approvePermissions = true)

        val snaps = MiniAppVersions.list(context, appId)
        assertEquals(1, snaps.size)
        assertEquals(1, snaps[0].versionCode)

        val rec = MiniAppPlatformStore.rollback(context, appId)
        assertNotNull(rec)
        assertEquals(1, rec!!.manifest.versionCode)
        val code = MiniAppStorage.read(context, appId, "main.js")
        assertEquals("function onStart(){}", code)
        // veri korunur
        val got = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "storage.get", """{"key":"k"}"""))
        assertEquals("v", got.getJSONObject("data").getString("value"))
        assertTrue(MiniAppAudit.recent(context, appId).any { it.kind == "rollback" })
    }

    @Test
    fun `snapshots are pruned to the configured limit`() {
        var code = 1
        repeat(8) {
            code += 1
            val m = MiniAppManifest.parse(
                manifestJson.replace("\"version\":\"1.0.0\",\"versionCode\":1", "\"version\":\"1.$code.0\",\"versionCode\":$code"),
            )!!
            MiniAppPlatformStore.update(context, m, mapOf("main.js" to "// v$code"), "test", approvePermissions = true)
        }
        val snaps = MiniAppVersions.list(context, appId)
        assertEquals(MiniAppLimits.SNAPSHOTS, snaps.size)
        assertEquals(4, snaps.first().versionCode) // 1,2,3 silindi → 4..8 kalır
        assertEquals(8, snaps.last().versionCode)
    }

    @Test
    fun `rollback without a snapshot returns null`() {
        assertNull(MiniAppPlatformStore.rollback(context, appId))
    }

    // ---- secret mask ----

    @Test
    fun `secret mask redacts common credential shapes`() {
        assertFalse(MiniAppSecretMask.mask("sk-abcdefghijklmnopqrstuvwxyz012345").contains("sk-abcdef"))
        assertFalse(MiniAppSecretMask.mask("ghp_ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789").contains("ghp_ABC"))
        assertFalse(MiniAppSecretMask.mask("AKIAIOSFODNN7EXAMPLE").contains("AKIAIOSFODNN"))
        val masked = MiniAppSecretMask.mask("password=hunter2")
        assertTrue(masked.contains("••••"))
        assertFalse(masked.contains("hunter2"))
        val pem = MiniAppSecretMask.mask("-----BEGIN RSA PRIVATE KEY-----\nabc\n-----END RSA PRIVATE KEY-----")
        assertFalse(pem.contains("abc"))
        assertTrue(MiniAppSecretMask.containsSecret("x sk-abcdefghijklmnopqrstuvwxyz012345 y"))
        assertFalse(MiniAppSecretMask.containsSecret("merhaba dünya"))
        assertEquals("düz metin", MiniAppSecretMask.mask("düz metin"))
    }

    // ---- new bridge methods ----

    @Test
    fun `app version reports manifest version and api version`() {
        val r = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "app.version", "{}"))
        assertTrue(r.getBoolean("ok"))
        val d = r.getJSONObject("data")
        assertEquals("1.0.0", d.getString("version"))
        assertEquals(1, d.getInt("versionCode"))
        assertEquals(MiniAppLimits.API_VERSION, d.getString("apiVersion"))
    }

    @Test
    fun `files append move and stat`() {
        assertTrue(JSONObject(MiniAppBridgeV2.dispatch(context, appId, "files.write", """{"path":"data/a.txt","body":"bir"}""")).getBoolean("ok"))
        assertTrue(JSONObject(MiniAppBridgeV2.dispatch(context, appId, "files.append", """{"path":"data/a.txt","body":"\\niki"}""")).getBoolean("ok"))
        val st = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "files.stat", """{"path":"data/a.txt"}"""))
        assertTrue(st.getBoolean("ok"))
        assertTrue(st.getJSONObject("data").getBoolean("exists"))
        assertTrue(st.getJSONObject("data").getLong("size") > 0L)

        val mv = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "files.move", """{"from":"data/a.txt","to":"data/b.txt"}"""))
        assertTrue(mv.getBoolean("ok"))
        assertTrue(mv.getJSONObject("data").getBoolean("moved"))
        assertFalse(JSONObject(MiniAppBridgeV2.dispatch(context, appId, "files.exists", """{"path":"data/a.txt"}"""))
            .getJSONObject("data").getBoolean("exists"))

        val escape = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "files.move", """{"from":"data/b.txt","to":"../gap.txt"}"""))
        assertFalse(escape.getBoolean("ok"))
    }

    @Test
    fun `cache set get clear is separate from kv`() {
        assertTrue(JSONObject(MiniAppBridgeV2.dispatch(context, appId, "cache.set", """{"key":"c1","value":"x"}""")).getBoolean("ok"))
        val got = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "cache.get", """{"key":"c1"}"""))
        assertEquals("x", got.getJSONObject("data").getString("value"))
        val kv = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "storage.get", """{"key":"c1"}"""))
        assertTrue(kv.getJSONObject("data").isNull("value"))
        assertTrue(JSONObject(MiniAppBridgeV2.dispatch(context, appId, "cache.clear", "{}")).getBoolean("ok"))
        val after = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "cache.get", """{"key":"c1"}"""))
        assertTrue(after.getJSONObject("data").isNull("value"))
    }

    @Test
    fun `timer cancelAll and events once are wired`() {
        val r = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "timer.cancelAll", "{}"))
        assertTrue(r.getBoolean("ok"))
        assertTrue(r.getJSONObject("data").getBoolean("cancelled"))
        val once = JSONObject(MiniAppBridgeV2.dispatch(context, appId, "events.once", """{"topic":"test.topic"}"""))
        assertTrue(once.getBoolean("ok"))
        assertEquals("test.topic", once.getJSONObject("data").getString("subscribed"))
    }

    @Test
    fun `api catalog covers new v2 methods with permissions`() {
        for (m in listOf(
            "app.version", "app.settings.get", "app.settings.set", "app.share",
            "files.append", "files.move", "files.stat", "cache.get", "cache.set", "cache.clear",
            "timer.cancelAll", "events.once", "power.wakeLock",
        )) {
            assertNotNull("katalogda yok: $m", MiniAppApiCatalog.find(m))
        }
        assertEquals("config", MiniAppApiCatalog.permissionFor("app.settings.set", emptyMap()))
        assertEquals("share", MiniAppApiCatalog.permissionFor("app.share", emptyMap()))
        assertEquals("storage", MiniAppApiCatalog.permissionFor("cache.get", emptyMap()))
        assertTrue(MiniAppApiCatalog.json().length() >= 54)
        assertTrue(MiniAppApiCatalog.permissionsJson().length() >= 31)
    }

    @Test
    fun `api markdown mentions v2 methods and new permissions`() {
        val md = MiniAppApiCatalog.markdown()
        assertTrue(md.contains("app.settings.set"))
        assertTrue(md.contains("files.append"))
        assertTrue(md.contains("config"))
        assertTrue(md.contains("share"))
    }

    // ---- migration ----

    @Test
    fun `storage schema migration creates folders is idempotent and heals manifest`() {
        MiniAppMigration.resetForTest(context)
        // manifest.json kurtarma senaryosu: sil, göç yeniden yazmalı
        File(MiniAppStorage.appDir(context, appId), "manifest.json").delete()
        val r1 = MiniAppMigration.migrateIfNeeded(context)
        assertTrue(r1.changed)
        assertEquals(MiniAppMigration.SCHEMA, r1.to)
        assertEquals(1, r1.manifestsHealed)
        for (sub in listOf("assets", "data", "config", "versions", "logs", "code")) {
            assertTrue("klasör yok: $sub", File(MiniAppStorage.appDir(context, appId), sub).isDirectory)
        }
        assertTrue(File(MiniAppStorage.appDir(context, appId), "manifest.json").isFile)
        val r2 = MiniAppMigration.migrateIfNeeded(context)
        assertFalse("ikinci çağrı no-op olmalı", r2.changed)
        assertEquals(MiniAppMigration.SCHEMA, MiniAppMigration.schema(context))
    }

    // ---- audit ----

    @Test
    fun `audit caps at 2000 lines and rotates overflow into a daily archive`() {
        val logDir = File(context.filesDir, "miniapp_logs")
        val logFile = File(logDir, "$appId.jsonl")
        logFile.parentFile?.mkdirs()
        logFile.writeText((1..2005).joinToString("\n") { "satır $it" })
        MiniAppAudit.record(context, appId, "test", "bir")
        val lines = logFile.readLines()
        assertTrue(lines.size <= 2000)
        val archives = logDir.listFiles()?.filter { it.name.startsWith("$appId-") } ?: emptyList()
        assertTrue(archives.isNotEmpty())
    }
}
