package com.openminis.app.miniapp

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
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
 * [T-miniapp-bridge] Köprü sözleşmesi: yöntem izin listesi, dosya yolu
 * güvenliği (uygulama klasörü dışına çıkılamaz), boyut sınırları ve
 * uygulama başına aç/kapat bayrağı.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MiniAppBridgeTest {

    private lateinit var context: Context
    private val appId = "bridge-test"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        MiniAppStore.resetForTest()
        File(context.filesDir, "miniapps").deleteRecursively()
        MiniAppBridge.setEnabled(context, appId, false)
        MiniAppStore.add(context, MiniApp(id = appId, name = "Köprü Uygulaması", kind = "web", value = "<b>x</b>"))
        // [T-miniapp-v1-bridge-delegate] The v1 bridge now delegates to
        // BridgeV2, which requires the grant + the enabled flag. Enabling is
        // the user consent for the v1 data scope (storage + files).
        MiniAppBridge.setEnabled(context, appId, true)
    }

    @After
    fun tearDown() {
        MiniAppBridge.setEnabled(context, appId, false)
        File(context.filesDir, "miniapps").deleteRecursively()
        MiniAppStore.resetForTest()
    }

    private fun call(method: String, args: String = "{}"): JSONObject =
        JSONObject(MiniAppBridge.dispatch(context, appId, method, args))

    @Test
    fun `bridge is off by default and toggles per app`() {
        MiniAppBridge.setEnabled(context, appId, false)
        assertFalse(MiniAppBridge.enabled(context, appId))
        assertFalse(call("info").getBoolean("ok"))
        MiniAppBridge.setEnabled(context, appId, true)
        assertTrue(MiniAppBridge.enabled(context, appId))
        assertFalse(MiniAppBridge.enabled(context, "baska-uygulama"))
    }

    @Test
    fun `unknown methods are refused`() {
        val r = call("shell.exec", """{"cmd":"id"}""")
        assertFalse(r.getBoolean("ok"))
        assertTrue(r.getString("error").contains("bilinmeyen yöntem"))
        assertFalse(MiniAppBridge.METHODS.any { it.startsWith("shell") })
    }

    @Test
    fun `info returns the app identity`() {
        val r = call("info")
        assertTrue(r.getBoolean("ok"))
        assertEquals(appId, r.getJSONObject("data").getString("id"))
        assertEquals("Köprü Uygulaması", r.getJSONObject("data").getString("name"))
    }

    @Test
    fun `storage set and get round-trip through data kv file`() {
        assertTrue(call("storage.set", """{"key":"tema","value":"koyu"}""").getBoolean("ok"))
        val r = call("storage.get", """{"key":"tema"}""")
        assertEquals("koyu", r.getJSONObject("data").getString("value"))
        // kalıcı dosya: v2 deposu data/.minis-kv.json
        val kv = File(MiniAppStorage.appDir(context, appId), "data/.minis-kv.json")
        assertTrue(kv.isFile)
        assertTrue(kv.readText().contains("koyu"))
    }

    @Test
    fun `storage get of a missing key returns null value`() {
        val r = call("storage.get", """{"key":"yok"}""")
        assertTrue(r.getBoolean("ok"))
        assertTrue(r.getJSONObject("data").isNull("value"))
    }

    @Test
    fun `files write read list delete work inside the app folder`() {
        assertTrue(call("files.write", """{"path":"data/not.txt","body":"merhaba"}""").getBoolean("ok"))
        assertEquals("merhaba", call("files.read", """{"path":"data/not.txt"}""").getJSONObject("data").getString("body"))
        val files = call("files.list").getJSONObject("data").getJSONArray("files")
        val list = (0 until files.length()).map { files.getString(it) }
        assertTrue(list.contains("data/not.txt"))
        assertTrue(call("files.delete", """{"path":"data/not.txt"}""").getBoolean("ok"))
        assertFalse(call("files.read", """{"path":"data/not.txt"}""").getBoolean("ok"))
    }

    @Test
    fun `path traversal and absolute paths are rejected`() {
        for (bad in listOf("../escape.txt", "data/../../escape.txt", "/etc/hosts", "")) {
            val r = call("files.write", JSONObject().put("path", bad).put("body", "x").toString())
            assertFalse("yol kabul edilmemeli: $bad", r.getBoolean("ok"))
        }
        assertFalse(File(MiniAppStorage.appDir(context, appId).parentFile, "escape.txt").exists())
    }

    @Test
    fun `oversized read and write are refused`() {
        val big = "x".repeat(600 * 1024)
        val w = call("files.write", JSONObject().put("path", "data/big.txt").put("body", big).toString())
        assertFalse(w.getBoolean("ok"))
        assertTrue(w.getString("error").contains("çok büyük"))
        // doğrudan dosyaya yazıp okumayı dene: v2 okuma sınırı 512 KB
        val big2 = File(MiniAppStorage.appDir(context, appId), "data/big2.txt")
        big2.parentFile?.mkdirs()
        big2.writeText("y".repeat(600 * 1024))
        val r = call("files.read", """{"path":"data/big2.txt"}""")
        assertFalse(r.getBoolean("ok"))
        assertTrue(r.getString("error").contains("çok büyük"))
    }

    @Test
    fun `javascript shim exposes the allowed surface only`() {
        assertTrue(MiniAppBridge.JS_SHIM.contains("window.minis"))
        assertTrue(MiniAppBridge.JS_SHIM.contains("window.__minis__"))
        assertTrue(MiniAppBridge.JS_SHIM.contains("storage"))
        assertTrue(MiniAppBridge.JS_SHIM.contains("files"))
        assertFalse(MiniAppBridge.JS_SHIM.contains("shell"))
    }

    @Test
    fun `js bridge facade routes through the single dispatcher`() {
        val bridge = MiniAppJsBridge(context, appId)
        val r = JSONObject(bridge.call("info", "{}"))
        assertTrue(r.getBoolean("ok"))
        val bad = JSONObject(bridge.call("nope", "{}"))
        assertFalse(bad.getBoolean("ok"))
    }
}
