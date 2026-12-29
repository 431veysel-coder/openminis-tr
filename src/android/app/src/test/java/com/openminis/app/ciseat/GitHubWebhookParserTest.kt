package com.openminis.app.ciseat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-ci-webhook] workflow_run gövdesi → CiSignal.RunObserved (olay tetikleyici). */
class GitHubWebhookParserTest {

    private fun body(action: String = "completed", branch: String = "integration/ekosistem-v3", id: Long = 42L, conclusion: String = "failure") =
        """{"action":"$action","workflow_run":{"id":$id,"head_branch":"$branch","head_sha":"abc123","conclusion":"$conclusion","name":"PR Checks"}}"""

    @Test
    fun completed_failure_maps_to_not_ok_signal() {
        val sig = GitHubWebhookParser.toSignal(body())
        assertNotNull(sig)
        assertEquals("integration/ekosistem-v3", sig!!.branch)
        assertEquals(42L, sig.runId)
        assertFalse(sig.ok)
        assertEquals("abc123", sig.sha)
    }

    @Test
    fun completed_success_maps_to_ok_signal() {
        val sig = GitHubWebhookParser.toSignal(body(conclusion = "success"))
        assertTrue(sig!!.ok)
    }

    @Test
    fun non_completed_action_and_bad_body_are_ignored() {
        assertNull(GitHubWebhookParser.toSignal(body(action = "in_progress")))
        assertNull(GitHubWebhookParser.toSignal("bozuk"))
        assertNull(GitHubWebhookParser.toSignal(null))
        assertNull(GitHubWebhookParser.toSignal("""{"workflow_run":{"id":0}}"""))
    }

    @Test
    fun event_header_check_is_case_insensitive() {
        assertTrue(GitHubWebhookParser.isWorkflowRunEvent(mapOf("x-github-event" to "workflow_run")))
        assertFalse(GitHubWebhookParser.isWorkflowRunEvent(mapOf("X-GitHub-Event" to "push")))
    }
}
