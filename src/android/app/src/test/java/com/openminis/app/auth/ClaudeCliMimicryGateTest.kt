package com.openminis.app.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-claude-cli-mimicry-opt-in] The Claude CLI fingerprint must stay OFF
 * unless the user explicitly opted in (Settings → Providers or
 * `minis-config set security.claudeCliMimicry true`).
 */
class ClaudeCliMimicryGateTest {

    @Test
    fun `gate is off without init and without a prefs store`() {
        ClaudeCliMimicryGate.setPrefsForTest(null)
        assertFalse(ClaudeCliMimicryGate.enabled)
    }

    @Test
    fun `header set stays defined for the opt-in path`() {
        // The gate only decides whether the headers are sent; the header set
        // itself must remain available for users who opt in.
        val all = ClaudeCliMimicryHeaders.ALL.toMap()
        assertTrue(all.containsKey("User-Agent"))
        assertTrue(all.containsKey("X-App"))
        assertTrue(all["User-Agent"].orEmpty().startsWith("claude-cli/"))
    }
}
