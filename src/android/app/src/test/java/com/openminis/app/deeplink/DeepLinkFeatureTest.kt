package com.openminis.app.deeplink

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** [T-feature-deeplink] minis://feature/<id> → OpenFeature; boş id → Unknown. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class DeepLinkFeatureTest {

    @Test
    fun feature_uri_yields_open_feature() {
        val a = DeepLinkHandler.parse(Uri.parse("minis://feature/shizuku_layer"))
        assertTrue(a is DeepLinkAction.OpenFeature)
        assertEquals("shizuku_layer", (a as DeepLinkAction.OpenFeature).featureId)
    }

    @Test
    fun empty_feature_id_is_unknown() {
        assertTrue(DeepLinkHandler.parse(Uri.parse("minis://feature/")) is DeepLinkAction.Unknown)
    }

    @Test
    fun existing_settings_route_still_works() {
        assertTrue(DeepLinkHandler.parse(Uri.parse("minis://settings/features")) is DeepLinkAction.OpenSettingsScreen)
    }
}
