package com.openminis.app.ciseat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CiActionsClientTest {

    @Test
    fun parseOwnerRepo_handlesHttpsSshAndTokenUrls() {
        assertEquals("431veysel-coder" to "openminis-tr",
            CiActionsClient.parseOwnerRepo("https://github.com/431veysel-coder/openminis-tr.git"))
        assertEquals("431veysel-coder" to "openminis-tr",
            CiActionsClient.parseOwnerRepo("git@github.com:431veysel-coder/openminis-tr.git"))
        assertEquals("431veysel-coder" to "openminis-tr",
            CiActionsClient.parseOwnerRepo("https://x-access-token:ghp_abc@github.com/431veysel-coder/openminis-tr"))
        assertEquals("a" to "b", CiActionsClient.parseOwnerRepo("https://github.com/a/b"))
    }

    @Test
    fun parseOwnerRepo_returnsNullForNonGithubOrEmpty() {
        assertNull(CiActionsClient.parseOwnerRepo(null))
        assertNull(CiActionsClient.parseOwnerRepo(""))
        assertNull(CiActionsClient.parseOwnerRepo("https://gitlab.com/a/b.git"))
        assertNull(CiActionsClient.parseOwnerRepo("https://github.com/onlyowner"))
    }

    @Test
    fun run_activeAndOkFlags() {
        val running = CiActionsClient.Run(1, "Android APK", "main", "in_progress", null, 0, 0, "", "")
        val ok = CiActionsClient.Run(2, "Android APK", "main", "completed", "success", 0, 0, "", "")
        val failed = CiActionsClient.Run(3, "Android APK", "main", "completed", "failure", 0, 0, "", "")
        assertTrue(running.active)
        assertTrue(ok.ok)
        assertTrue(failed.status == "completed" && !failed.ok)
    }

    @Test
    fun job_failedFlag() {
        val j = CiActionsClient.Job(10, "Build", "completed", "failure", null, null, emptyList())
        val ok = CiActionsClient.Job(11, "Build", "completed", "success", null, null, emptyList())
        assertTrue(j.failed)
        assertTrue(!ok.failed)
    }

    @Test
    fun buildPrompt_carriesWorkflowBranchFailedJobsAndLogTail() {
        val p = BuildSeat.buildPrompt(
            workflow = "Android APK",
            branch = "feature/x",
            failed = listOf("Build Minis X Ultra APK"),
            logs = "e: unresolved reference R",
        )
        assertTrue(p.contains("Android APK"))
        assertTrue(p.contains("feature/x"))
        assertTrue(p.contains("Build Minis X Ultra APK"))
        assertTrue(p.contains("unresolved reference R"))
    }
}
