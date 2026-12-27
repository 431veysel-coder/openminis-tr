package com.openminis.app.tools

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.openminis.app.miniapp.MiniApp
import com.openminis.app.miniapp.MiniAppBridge
import com.openminis.app.miniapp.MiniAppStore
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * [T-miniapp-bridge] Ajanın `miniapp` aracı üzerinden köprüyü açıp
 * kapatabilmesi: `action=bridge, id, value=on|off|status`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MiniAppToolBridgeTest {

    private lateinit var context: Context
    private val appId = "tool-bridge-app"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        MiniAppStore.resetForTest()
        File(context.filesDir, "miniapps").deleteRecursively()
        MiniAppBridge.setEnabled(context, appId, false)
        MiniAppStore.add(context, MiniApp(id = appId, name = "Köprü Test", kind = "web", value = "<b>x</b>"))
    }

    @After
    fun tearDown() {
        MiniAppBridge.setEnabled(context, appId, false)
        MiniAppStore.resetForTest()
    }

    private fun run(json: String) = MiniAppTool.execute(json, null, context)

    @Test
    fun `status reports off by default`() {
        val r = run("""{"action":"bridge","id":"$appId"}""")
        assertTrue(r.success)
        assertTrue(r.output.contains("kapalı"))
    }

    @Test
    fun `on and off flip the per-app flag`() {
        val on = run("""{"action":"bridge","id":"$appId","value":"on"}""")
        assertTrue(on.success)
        assertTrue(MiniAppBridge.enabled(context, appId))
        assertTrue(run("""{"action":"bridge","id":"$appId"}""").output.contains("açık"))

        val off = run("""{"action":"bridge","id":"$appId","value":"off"}""")
        assertTrue(off.success)
        assertFalse(MiniAppBridge.enabled(context, appId))
    }

    @Test
    fun `unknown app id is refused and does not touch the flag`() {
        val r = run("""{"action":"bridge","id":"yok-boyle","value":"on"}""")
        assertFalse(r.success)
        assertTrue(r.output.contains("Bulunamadı"))
        assertFalse(MiniAppBridge.enabled(context, "yok-boyle"))
    }

    @Test
    fun `bridge action is not treated as a read-only action by the gate`() {
        val cmd = com.openminis.app.security.WorkToolGatePolicy.classify("miniapp", """{"action":"bridge"}""")
        assertFalse(com.openminis.app.security.WorkToolGatePolicy.isReadOnly("miniapp", """{"action":"bridge"}"""))
        assertTrue(cmd.why.contains("state change"))
    }
}
