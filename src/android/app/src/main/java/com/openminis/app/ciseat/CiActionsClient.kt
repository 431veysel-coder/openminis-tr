package com.openminis.app.ciseat

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * [T-build-seat] GitHub Actions REST istemcisi: Git panelinin Build sekmesi
 * workflow kosularini, job'larini ve basarisiz job logunun kuyrugunu okur.
 *
 * Token cagiran taraftan verilir (EnvVarRepository -> GITHUB_TOKEN); burada
 * saklanmaz, loglanmaz. Ag cagrilari blocking'dir: IO dispatcher'da cagir.
 */
class CiActionsClient(private val token: String) {

    data class Run(
        val id: Long,
        val name: String,
        val branch: String,
        val status: String,
        val conclusion: String?,
        val createdAtMs: Long,
        val updatedAtMs: Long,
        val htmlUrl: String,
        val headSha: String,
    ) {
        val active: Boolean get() = status == "in_progress" || status == "queued" || status == "waiting" || status == "pending"
        val ok: Boolean get() = conclusion == "success"
    }

    data class Step(val name: String, val status: String, val conclusion: String?)
    data class Job(
        val id: Long,
        val name: String,
        val status: String,
        val conclusion: String?,
        val startedAtMs: Long?,
        val completedAtMs: Long?,
        val steps: List<Step>,
    ) {
        val failed: Boolean get() = conclusion == "failure" || conclusion == "cancelled" || conclusion == "timed_out"
    }

    private fun get(path: String, accept: String = "application/vnd.github+json"): HttpURLConnection {
        val conn = URL("https://api.github.com$path").openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Accept", accept)
        conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        return conn
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use(BufferedReader::readText) ?: ""
        if (conn.responseCode !in 200..299) {
            throw IllegalStateException("GitHub API ${conn.responseCode}: ${text.take(180)}")
        }
        return text
    }

    /** Bir depodaki son kosular; `branch` bos ise tum dallar. */
    fun runs(owner: String, repo: String, branch: String?, perPage: Int = 12): List<Run> {
        val q = buildString {
            append("/repos/$owner/$repo/actions/runs?per_page=$perPage")
            if (!branch.isNullOrBlank()) append("&branch=").append(URLEncoder.encode(branch, "UTF-8"))
        }
        val body = readBody(get(q))
        val arr: JSONArray = JSONObject(body).optJSONArray("workflow_runs") ?: JSONArray()
        val out = ArrayList<Run>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out += Run(
                id = o.optLong("id"),
                name = o.optString("name"),
                branch = o.optString("head_branch"),
                status = o.optString("status"),
                conclusion = o.optString("conclusion").takeIf { it.isNotBlank() && it != "null" },
                createdAtMs = parseIso(o.optString("created_at")),
                updatedAtMs = parseIso(o.optString("updated_at")),
                htmlUrl = o.optString("html_url"),
                headSha = o.optString("head_sha"),
            )
        }
        return out
    }

    fun jobs(owner: String, repo: String, runId: Long): List<Job> {
        val body = readBody(get("/repos/$owner/$repo/actions/runs/$runId/jobs?per_page=30"))
        val arr: JSONArray = JSONObject(body).optJSONArray("jobs") ?: JSONArray()
        val out = ArrayList<Job>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val steps = ArrayList<Step>()
            val sa = o.optJSONArray("steps")
            if (sa != null) {
                for (j in 0 until sa.length()) {
                    val s = sa.getJSONObject(j)
                    steps += Step(
                        name = s.optString("name"),
                        status = s.optString("status"),
                        conclusion = s.optString("conclusion").takeIf { it.isNotBlank() && it != "null" },
                    )
                }
            }
            out += Job(
                id = o.optLong("id"),
                name = o.optString("name"),
                status = o.optString("status"),
                conclusion = o.optString("conclusion").takeIf { it.isNotBlank() && it != "null" },
                startedAtMs = o.optString("started_at").let { if (it.isBlank()) null else parseIso(it) },
                completedAtMs = o.optString("completed_at").let { if (it.isBlank()) null else parseIso(it) },
                steps = steps,
            )
        }
        return out
    }

    /** Basarisiz job logunun kuyrugu (GitHub 302 -> imzali URL; HttpURLConnection izler). */
    fun logTail(owner: String, repo: String, jobId: Long, maxChars: Int = 6000): String {
        val conn = get("/repos/$owner/$repo/actions/jobs/$jobId/logs", accept = "application/vnd.github+json")
        conn.instanceFollowRedirects = true
        val text = readBody(conn)
        return if (text.length <= maxChars) text else text.takeLast(maxChars)
    }

    companion object {
        /** "owner/repo" cikarimi: https, ssh ve x-access-token'li URL'ler. */
        fun parseOwnerRepo(remote: String?): Pair<String, String>? {
            val raw = remote?.trim().orEmpty()
            if (raw.isEmpty()) return null
            val at = raw.indexOf("github.com")
            if (at < 0) return null
            val cleaned = raw.substring(at + "github.com".length).trimStart(':', '/').removeSuffix(".git")
            val parts = cleaned.split('/')
            if (parts.size < 2) return null
            val owner = parts[0]
            val repo = parts[1].substringBefore('?')
            if (owner.isBlank() || repo.isBlank()) return null
            return owner to repo
        }

        internal fun parseIso(raw: String): Long =
            runCatching {
                java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
                    .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                    .parse(raw)?.time ?: 0L
            }.getOrDefault(0L)
    }
}
