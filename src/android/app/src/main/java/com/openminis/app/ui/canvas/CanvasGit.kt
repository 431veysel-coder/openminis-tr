package com.openminis.app.ui.canvas

import com.openminis.app.sandbox.ExecutionCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [T-live-canvas-git] Tuval içinde Git işlemleri için minis git MCP server wrapper.
 * ChatViewModel üzerinden değil, doğrudan ExecutionCoordinator ile guest shell'de çalışır.
 */
object CanvasGit {

    data class Result(val exitCode: Int, val output: String, val error: String)

    /**
     * Git komutu çalıştır (guest'te /var/minis/workspace/<project> içinde).
     * @param projectRelative proje göreli yolu (örn. "designer" veya "sites/myapp")
     * @param args git alt komutu ve argümanları (örn. listOf("status"), listOf("diff"), listOf("commit", "-m", "msg"))
     */
    suspend fun run(projectRelative: String, vararg args: String): Result = withContext(Dispatchers.IO) {
        val guestPath = "/var/minis/workspace/$projectRelative"
        val cmd = "cd $guestPath && git ${args.joinToString(" ")}"
        val res = ExecutionCoordinator.runGuestShell(cmd, timeoutMs = 30000)
        Result(res.exitCode, res.output, res.error)
    }

    /** `git status --short` */
    suspend fun status(projectRelative: String): Result = run(projectRelative, "status", "--short")

    /** `git diff` */
    suspend fun diff(projectRelative: String): Result = run(projectRelative, "diff")

    /** `git log --oneline -20` */
    suspend fun log(projectRelative: String): Result = run(projectRelative, "log", "--oneline", "-20")

    /** `git add .` */
    suspend fun addAll(projectRelative: String): Result = run(projectRelative, "add", ".")

    /** `git commit -m "message"` */
    suspend fun commit(projectRelative: String, message: String): Result = run(projectRelative, "commit", "-m", message)

    /** `git push` */
    suspend fun push(projectRelative: String): Result = run(projectRelative, "push")

    /** `git pull` */
    suspend fun pull(projectRelative: String): Result = run(projectRelative, "pull")

    /** Check if directory is a git repo */
    suspend fun isRepo(projectRelative: String): Boolean = run(projectRelative, "rev-parse", "--git-dir").exitCode == 0

    /** Initialize git repo */
    suspend fun init(projectRelative: String): Result = run(projectRelative, "init")
}