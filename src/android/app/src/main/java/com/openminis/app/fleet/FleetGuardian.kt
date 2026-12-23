package com.openminis.app.fleet

/**
 * [T-agent-fleet] Bekçi (guardian) saf karar motoru — Android'den bağımsız,
 * JVM'de doğrudan test edilir.
 *
 * Girdi: görev + ajanın bekçi ayarı + şimdiki zaman.
 * Çıktı: sıradaki adım (yeniden dene / vazgeç / duraklat / devam et).
 * Yan etki yoktur; kalıcılığı [AgentFleetStore] uygular.
 */
object FleetGuardian {

    enum class Verdict { RETRY, GIVE_UP, PAUSE }

    data class Decision(
        val verdict: Verdict,
        /** RETRY ise görevin yeniden çalışabileceği en erken zaman. */
        val nextRetryAtMs: Long? = null,
        /** Kullanıcıya gösterilecek kısa açıklama. */
        val message: String = "",
    )

    /** Üstel geri çekilme: backoffMs * 2^(attempt-1), maxBackoffMs ile sınırlı. */
    fun backoffMs(policy: RetryPolicy, attempt: Int): Long {
        val exp = (attempt.coerceAtLeast(1) - 1).coerceAtMost(20)
        var delay = policy.backoffMs.coerceAtLeast(0L)
        repeat(exp) {
            delay = if (delay > Long.MAX_VALUE / 2) Long.MAX_VALUE else delay * 2
        }
        return minOf(delay, policy.maxBackoffMs.coerceAtLeast(0L))
    }

    /**
     * Görev bir hata ile kesildiğinde ne yapılacağına karar verir.
     * [failedTask.attempts] çağrıdan önce fiilen denenen sayıdır (0 = hiç denenmedi).
     */
    fun onFailure(
        failedTask: FleetTask,
        agent: FleetAgent,
        nowMs: Long,
        error: String,
    ): Decision {
        val cfg = agent.guardian
        val policy = cfg.retry
        val attempts = failedTask.attempts
        val canRetry = cfg.autoResume && attempts < policy.maxRetries
        if (canRetry) {
            val delay = backoffMs(policy, attempts)
            return Decision(
                verdict = Verdict.RETRY,
                nextRetryAtMs = nowMs + delay,
                message = "Görev ${failedTask.id} yeniden denenecek " +
                    "(${attempts + 1}/${policy.maxRetries}) — ${delay}ms sonra. Hata: $error",
            )
        }
        return Decision(
            verdict = Verdict.GIVE_UP,
            message = "Görev ${failedTask.id} başarısız: ${policy.maxRetries} deneme tükendi. Son hata: $error",
        )
    }

    /** Çalışan görev, ajanın izin verdiği en uzun süreyi aştı mı? */
    fun isStale(task: FleetTask, agent: FleetAgent, nowMs: Long): Boolean {
        if (task.status != TaskStatus.RUNNING) return false
        val started = task.startedAtMs ?: return false
        val limitMs = agent.guardian.maxRuntimeMinutes.coerceAtLeast(1) * 60_000L
        return nowMs - started > limitMs
    }

    /** Zamanı gelmiş yeniden denemeler (nextRetryAtMs <= now). */
    fun dueRetries(state: FleetState, nowMs: Long): List<FleetTask> =
        state.tasks.filter { it.status == TaskStatus.QUEUED && it.nextRetryAtMs != null && it.nextRetryAtMs <= nowMs }

    /** Süresi dolmuş çalışan görevler. */
    fun staleTasks(state: FleetState, nowMs: Long): List<FleetTask> =
        state.tasks.mapNotNull { t ->
            val a = state.agents.firstOrNull { it.id == t.agentId } ?: return@mapNotNull null
            if (isStale(t, a, nowMs)) t else null
        }
}
