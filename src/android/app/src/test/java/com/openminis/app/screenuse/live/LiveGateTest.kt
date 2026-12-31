package com.openminis.app.screenuse.live

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.openminis.app.screenuse.LiveScreenSession
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [T-canli-ekran-00-guvenlik] Tek kapı (consent + live_screen + live_intervention)
 * ve hassas uygulama filtresi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LiveGateTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("live_screen_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("live_intervention_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        LiveScreenSession.resetForTest(context)
    }

    @Test
    fun `gate blocks until consent and both switches are on`() {
        assertFalse(LiveGate.canStart(context).allowed)

        LiveScreenSession.grantConsent(context)
        assertFalse("live_screen anahtarı kapalıyken", LiveGate.canStart(context).allowed)

        LiveScreenSession.setUserEnabled(context, true)
        assertFalse("live_intervention kapalıyken", LiveGate.canStart(context).allowed)

        LiveInterventionPrefs.setEnabled(context, true)
        assertTrue(LiveGate.canStart(context).allowed)

        // live_screen kapatılınca tek kapı da kapanır (0.1 kuralı)
        LiveScreenSession.setUserEnabled(context, false)
        assertFalse(LiveGate.canStart(context).allowed)
    }

    @Test
    fun `sensitive app patterns match exact and prefix`() {
        assertTrue(LiveSensitiveApps.isSensitive("com.android.vending"))
        assertTrue(LiveSensitiveApps.isSensitive("com.android.vending.billing"))
        assertTrue(LiveSensitiveApps.isSensitive("com.x8bit.bitwarden"))
        assertFalse(LiveSensitiveApps.isSensitive("com.example.notes"))
        assertFalse(LiveSensitiveApps.isSensitive(null))
        assertFalse(LiveSensitiveApps.isSensitive(""))
        // kullanıcı listesi eklenir
        assertTrue(LiveSensitiveApps.isSensitive("com.custom.bank", extra = listOf("com.custom.bank")))
    }

    @Test
    fun `shouldSkipFrame respects the setting`() {
        assertTrue(LiveSensitiveApps.enabled(context)) // varsayılan açık
        assertTrue(LiveSensitiveApps.shouldSkipFrame(context, "com.android.vending"))
        assertFalse(LiveSensitiveApps.shouldSkipFrame(context, "com.example.notes"))
        assertFalse(LiveSensitiveApps.shouldSkipFrame(context, null))

        LiveSensitiveApps.setEnabled(context, false)
        assertFalse(LiveSensitiveApps.shouldSkipFrame(context, "com.android.vending"))
    }

    @Test
    @Test
    fun `audit masks api keys and bearer tokens`() {
        val masked = com.openminis.app.screenuse.LiveScreenMetrics.maskSecrets(
            "wss://x/y?key=AIzaSyABCDEF123&foo=1 Bearer abcdefghijklmnop",
        )
        assertFalse(masked.contains("AIzaSyABCDEF123"))
        assertFalse(masked.contains("abcdefghijklmnop"))
        assertTrue(masked.contains("key=***"))
        assertTrue(masked.contains("Bearer ***"))
    }
}
