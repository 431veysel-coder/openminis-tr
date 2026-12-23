package com.openminis.app.ui.canvas

import com.openminis.app.sandbox.ExecutionCoordinator

/**
 * [T-live-canvas-git] Tuval içinde Git işlemleri: guest shell'de
 * [ExecutionCoordinator.execute] üzerinden `git` komutlarını çalıştırır.
 * Yollar [CanvasPathGuard] ile workspace'e sınırlıdır; argümanlar
 * tek-tırnak içine alınarak kabuk enjeksiyonu engellenir.
 */
object CanvasGit {

    data class Result(val exitCode: Int, val output: String) {
        val ok: Boolean get() = exitCode == 0
    }

    private fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    suspend fun run(sessionId: String, projectRelative: String, vararg args: String): Result {
        val guest = CanvasPathGuard.guestPath(projectRelative)
            ?: return Result(1, "Geçersiz proje yolu: $projectRelative")
        if (args.isEmpty()) return Result(2, "git argümanı yok")
        val cmd = "cd " + quote(guest) + " && git " + args.joinToString(" ") { quote(it) }
        val res = ExecutionCoordinator.execute(sessionId, cmd, timeout = 30_000L)
        return Result(res.exitCode, res.output)
    }

    suspend fun status(sessionId: String, projectRelative: String): Result =
        run(sessionId, projectRelative, "status", "--short")

    suspend fun diff(sessionId: String, projectRelative: String): Result =
        run(sessionId, projectRelative, "diff")

    suspend fun log(sessionId: String, projectRelative: String): Result =
        run(sessionId, projectRelative, "log", "--oneline", "-20")

    suspend fun addAll(sessionId: String, projectRelative: String): Result =
        run(sessionId, projectRelative, "add", ".")

    suspend fun commit(sessionId: String, projectRelative: String, message: String): Result =
        run(sessionId, projectRelative, "commit", "-m", message)

    suspend fun isRepo(sessionId: String, projectRelative: String): Boolean =
        run(sessionId, projectRelative, "rev-parse", "--git-dir").ok

    suspend fun init(sessionId: String, projectRelative: String): Result =
        run(sessionId, projectRelative, "init")
}