package com.openminis.app.desktop

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** [T-desktop-session-grant] Oturumluk geçici AI izni: bellekde, temizlenebilir. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class DesktopAccessSessionTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DesktopPrefs.resetForTest(context)
        DesktopAccessController.clearAllSessions()
    }

    @After
    fun tearDown() = setUp()

    @Test
    fun session_grant_is_off_by_default() {
        assertFalse(DesktopAccessController.sessionGrant("s1"))
        assertFalse(DesktopAccessController.canAiView(context, "s1"))
        assertFalse(DesktopAccessController.canAiControl(context, "s1"))
    }

    @Test
    fun grant_enables_view_and_control_for_the_session_only() {
        DesktopAccessController.grantForSession("s1")
        assertTrue(DesktopAccessController.canAiView(context, "s1"))
        assertTrue(DesktopAccessController.canAiControl(context, "s1"))
        assertFalse(DesktopAccessController.canAiView(context, "s2"))
    }

    @Test
    fun clear_session_revokes_and_prefs_still_work() {
        DesktopAccessController.grantForSession("s1")
        DesktopAccessController.clearSession("s1")
        assertFalse(DesktopAccessController.sessionGrant("s1"))
        DesktopAccessController.setLiveGate(context, true)
        DesktopPrefs.setAiView(context, true)
        assertTrue(DesktopAccessController.canAiView(context, "s1"))
    }
}
