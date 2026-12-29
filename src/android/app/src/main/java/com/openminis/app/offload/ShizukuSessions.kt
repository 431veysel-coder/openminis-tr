package com.openminis.app.offload

/**
 * [T-shizuku-sessions] Shizuku komut oturumları (bellekte, en çok 4, 120 sn boşta
 * otomatik kapanış) ve arka plan iş defteri (18 sn tavan).
 *
 * Saf Kotlin — Android bağımlılığı yok. `cd`/`export` satırları oturum
 * durumunu günceller; yürütme katmanı (ShizukuOffloadHandler) yalnız bu
 * durumu okur.
 */
data class ShizukuSessionState(
    val id: String,
    val cwd: String = "/",
    val env: Map<String, String> = emptyMap(),
    val lastAtMs: Long = 0L,
)

data class ShizukuJob(
    val id: String,
    val command: String,
    val startedAtMs: Long,
    val finished: Boolean = false,
    val exitCode: Int = 0,
    val output: String = "",
) {
    /** [T-shizuku-jobs] 18 sn tavanı aşıldıysa zaman aşımı işaretlenir. */
    fun timedOut(nowMs: Long): Boolean = !finished && nowMs - startedAtMs > MAX_MS

    companion object {
        const val MAX_MS = 18_000L
    }
}

object ShizukuSessions {
    const val MAX_SESSIONS = 4
    const val IDLE_TIMEOUT_MS = 120_000L

    /** Boşta kalan oturumları kapatır; kapatılan id listesini döner. */
    fun expire(states: Map<String, ShizukuSessionState>, nowMs: Long, timeoutMs: Long = IDLE_TIMEOUT_MS): List<String> =
        states.values.filter { nowMs - it.lastAtMs > timeoutMs }.map { it.id }

    /** Yeni oturum ekle: tavan aşılırsa en eski (lastAtMs en küçük) düşer. */
    fun upsert(states: Map<String, ShizukuSessionState>, state: ShizukuSessionState): Map<String, ShizukuSessionState> {
        val out = LinkedHashMap(states)
        out[state.id] = state
        while (out.size > MAX_SESSIONS) {
            val victim = out.values.minByOrNull { it.lastAtMs }?.id ?: break
            out.remove(victim)
        }
        return out
    }

    /**
     * Tek satırlık oturum komutunu uygular: `cd <yol>` → cwd, `export K=V` → env.
     * Başka komut oturum durumunu değiştirmez (yalnız lastAtMs tazelenir).
     */
    fun applyLine(state: ShizukuSessionState, line: String, nowMs: Long): ShizukuSessionState {
        val t = line.trim()
        val base = state.copy(lastAtMs = nowMs)
        return when {
            t == "cd" || t == "cd ~" -> base.copy(cwd = "/")
            t.startsWith("cd ") -> {
                val arg = t.removePrefix("cd ").trim().trim('"', '\'')
                val next = if (arg.startsWith("/")) arg else "${state.cwd.trimEnd('/')}/$arg"
                base.copy(cwd = normalize(next))
            }
            t.startsWith("export ") -> {
                val kv = t.removePrefix("export ").trim()
                val eq = kv.indexOf('=')
                if (eq <= 0) base else base.copy(env = state.env + (kv.substring(0, eq).trim() to kv.substring(eq + 1).trim().trim('"', '\'')))
            }
            else -> base
        }
    }

    /** "/" tabanlı yolu sadeleştirir (`.` ve `..` çözülür). */
    private fun normalize(path: String): String {
        val parts = ArrayList<String>()
        path.split('/').forEach { seg ->
            when (seg) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts += seg
            }
        }
        return "/" + parts.joinToString("/")
    }
}

/** [T-shizuku-jobs] Arka plan iş defteri (bellekte, FIFO 20). */
object ShizukuJobs {
    const val MAX_JOBS = 20

    fun add(jobs: List<ShizukuJob>, job: ShizukuJob): List<ShizukuJob> = (jobs + job).takeLast(MAX_JOBS)

    fun finish(jobs: List<ShizukuJob>, id: String, exitCode: Int, output: String): List<ShizukuJob> =
        jobs.map { if (it.id == id) it.copy(finished = true, exitCode = exitCode, output = output.take(4000)) else it }

    /** Tavanı aşan işleri zaman aşımıyla kapatır (exitCode = -1). */
    fun reap(jobs: List<ShizukuJob>, nowMs: Long): List<ShizukuJob> =
        jobs.map { if (it.timedOut(nowMs)) it.copy(finished = true, exitCode = -1) else it }

    fun kill(jobs: List<ShizukuJob>, id: String): List<ShizukuJob> =
        jobs.map { if (it.id == id && !it.finished) it.copy(finished = true, exitCode = -2) else it }
}
