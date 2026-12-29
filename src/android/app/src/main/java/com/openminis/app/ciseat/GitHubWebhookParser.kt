package com.openminis.app.ciseat

import org.json.JSONObject

/**
 * [T-ci-webhook] GitHub `workflow_run` webhook gövdesini [CiSignal.RunObserved]'a
 * çevirir — tetikleyici bir **olay**dır (POST), zamanlayıcı değil.
 *
 * Beklenen gövde (GitHub Actions):
 * ```json
 * { "action": "completed",
 *   "workflow_run": { "id": 123, "head_branch": "feat/x", "head_sha": "abc",
 *                     "status": "completed", "conclusion": "failure" } }
 * ```
 * `conclusion` success → ok=true, aksi (failure/cancelled/timed_out/…) → ok=false.
 * `action` "completed" değilse ya da alanlar eksikse null döner (yok sayılır).
 */
object GitHubWebhookParser {

    /** Bilinen upstream olay adı: GitHub `X-GitHub-Event` başlığı. */
    const val EVENT_WORKFLOW_RUN = "workflow_run"

    data class Parsed(
        val branch: String,
        val runId: Long,
        val sha: String,
        val ok: Boolean,
        val name: String,
        val conclusion: String,
    )

    /** Gövdeyi ayrıştırır; geçersiz/ilgisiz gövdede null. */
    fun parseWorkflowRun(body: String?): Parsed? {
        if (body.isNullOrBlank()) return null
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val action = o.optString("action").ifBlank { "completed" }
        if (action != "completed") return null
        val run = o.optJSONObject("workflow_run") ?: return null
        val branch = run.optString("head_branch").trim()
        val runId = run.optLong("id", 0L)
        if (branch.isEmpty() || runId <= 0L) return null
        val conclusion = run.optString("conclusion").ifBlank { "unknown" }
        return Parsed(
            branch = branch,
            runId = runId,
            sha = run.optString("head_sha"),
            ok = conclusion == "success",
            name = run.optString("name"),
            conclusion = conclusion,
        )
    }

    /** Ayrıştırılan gövde → döngü sinyali (CiEventLoop'a doğrudan verilir). */
    fun toSignal(body: String?, atMs: Long = 0L): CiSignal.RunObserved? =
        parseWorkflowRun(body)?.let {
            CiSignal.RunObserved(branch = it.branch, runId = it.runId, sha = it.sha, ok = it.ok, atMs = atMs)
        }

    /** Başlık adı bu olay mı (X-GitHub-Event). */
    fun isWorkflowRunEvent(headers: Map<String, String>): Boolean =
        headers.entries.any { (k, v) -> k.equals("X-GitHub-Event", ignoreCase = true) && v.trim() == EVENT_WORKFLOW_RUN }
}
