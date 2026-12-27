package com.openminis.app.screenuse

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tur 4: canlı ekran oturumu — TTL sınırları, süre bitimi, diskten geri
 * yükleme ve kullanıcı anahtarı davranışı. Ekranın modele gönderilmesini
 * yöneten güvenlik kapısının çekirdeği.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LiveScreenSessionTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LiveScreenSession.resetForTest(context)
    }

    @After
    fun tearDown() {
        LiveScreenSession.resetForTest(context)
    }

    @Test
    fun `ttl is clamped to the allowed window`() {
        LiveScreenSession.setTtlSec(context, 1)
        assertEquals(LiveScreenSession.MIN_TTL_SEC, LiveScreenSession.ttlSec(context))
        LiveScreenSession.setTtlSec(context, 99_999)
        assertEquals(LiveScreenSession.MAX_TTL_SEC, LiveScreenSession.ttlSec(context))
        LiveScreenSession.setTtlSec(context, 240)
        assertEquals(240, LiveScreenSession.ttlSec(context))
    }

    @Test
    fun `default state is inactive and has zero remaining seconds`() {
        assertFalse(LiveScreenSession.state.value.active)
        assertFalse(LiveScreenSession.isActive())
        assertEquals(0, LiveScreenSession.remainingSec())
    }

    @Test
    fun `start activates the session and stop ends it`() {
        val until = LiveScreenSession.start(context, ttlSec = 120, by = "ai")
        assertTrue(until > System.currentTimeMillis())
        assertTrue(LiveScreenSession.isActive())
        val st = LiveScreenSession.state.value
        assertTrue(st.active)
        assertEquals("ai", st.by)
        assertEquals(120, st.ttlSec)
        assertTrue(LiveScreenSession.remainingSec() in 1..120)

        LiveScreenSession.stop(context)
        assertFalse(LiveScreenSession.isActive())
        assertFalse(LiveScreenSession.state.value.active)
    }

    @Test
    fun `expired session reports inactive and clears itself`() {
        LiveScreenSession.start(context, ttlSec = 15, by = "user")
        // son kullanma anını geçmişe çek
        LiveScreenSession.resetForTest(context)
        context.getSharedPreferences("live_screen_prefs", Context.MODE_PRIVATE)
            .edit().putLong("until_ms", System.currentTimeMillis() - 1_000).putString("by", "user").apply()
        LiveScreenSession.ensureRestored(context)
        assertFalse(LiveScreenSession.isActive())
        assertEquals(0, LiveScreenSession.remainingSec())
    }

    @Test
    fun `restore loads a still-valid session from disk`() {
        context.getSharedPreferences("live_screen_prefs", Context.MODE_PRIVATE)
            .edit()
            .putLong("until_ms", System.currentTimeMillis() + 60_000)
            .putString("by", "ai")
            .apply()
        LiveScreenSession.ensureRestored(context)
        assertTrue(LiveScreenSession.state.value.active)
        assertEquals("ai", LiveScreenSession.state.value.by)
        assertTrue(LiveScreenSession.remainingSec() > 0)
    }

    @Test
    fun `user toggle on starts a session and off stops it`() {
        LiveScreenSession.setUserEnabled(context, true)
        assertTrue(LiveScreenSession.userEnabled(context))
        assertTrue(LiveScreenSession.state.value.active)
        LiveScreenSession.setUserEnabled(context, false)
        assertFalse(LiveScreenSession.userEnabled(context))
        assertFalse(LiveScreenSession.state.value.active)
    }

    @Test
    fun `consent flag persists`() {
        assertFalse(LiveScreenSession.hasConsent(context))
        LiveScreenSession.grantConsent(context)
        assertTrue(LiveScreenSession.hasConsent(context))
    }
}
