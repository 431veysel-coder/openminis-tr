package com.openminis.app.fleet

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * [T-agent-fleet] Ekip Çalışma Alanı'nın kalıcı deposu.
 *
 * Konum: `filesDir/minis-global/fleet/` (guest'te `/var/minis/shared/fleet/`).
 *   fleet.json          — ajanlar + görev kuyruğu (atomik: tmp → rename)
 *   fleet-events.jsonl  — kullanıcıya uyarı olayları (en fazla 500 satır)
 *
 * Sohbetten bağımsızdır: sohbet kapansa da görev/deneme/checkpoint burada
 * kalır, [tick] ile yeniden denemeler ve süresi dolmuş çalışmalar işlenir.
 */
class AgentFleetStore(private val dir: File) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()

    private val stateFile: File get() = File(dir, FILE_STATE)
    private val eventsFile: File get() = File(dir, FILE_EVENTS)

    // ---------------------------------------------------------------- okuma/yazma

    fun load(): FleetState = synchronized(lock) {
        if (!stateFile.isFile) return FleetState()
        val text = runCatching { stateFile.readText() }.getOrNull() ?: return FleetState()
        if (text.isBlank()) return FleetState()
        runCatching { json.decodeFromString<FleetState>(text) }.getOrDefault(FleetState())
    }

    fun save(state: FleetState) = synchronized(lock) {
        dir.mkdirs()
        val tmp = File(dir, "$FILE_STATE.tmp")
        tmp.writeText(json.encodeToString(state))
        if (!tmp.renameTo(stateFile)) {
            stateFile.writeText(tmp.readText())
            tmp.delete()
        }
        Unit
    }

    private fun mutate(nowMs: Long, block: (FleetState) -> FleetState): FleetState = synchronized(lock) {
        val next = block(load()).copy(updatedAtMs = nowMs)
        save(next)
        next
    }

    // ---------------------------------------------------------------- ajan işlemleri

    fun addAgent(
        name: String,
        modelEntryId: String? = null,
        role: String? = null,
        guardian: GuardianConfig = GuardianConfig(),
        nowMs: Long = System.currentTimeMillis(),
    ): FleetAgent {
        val agent = FleetAgent(
            id = "agent-" + UUID.randomUUID().toString().take(8),
            name = name,
            modelEntryId = modelEntryId,
            role = role,
            guardian = guardian,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
        )
        mutate(nowMs) { it.copy(agents = it.agents + agent) }
        return agent
    }

    fun updateAgent(agentId: String, nowMs: Long, transform: (FleetAgent) -> FleetAgent): FleetAgent? {
        var result: FleetAgent? = null
        mutate(nowMs) { st ->
            st.copy(agents = st.agents.map { a ->
                if (a.id == agentId) transform(a).copy(updatedAtMs = nowMs).also { result = it } else a
            })
        }
        return result
    }

    fun removeAgent(agentId: String, nowMs: Long = System.currentTimeMillis()) {
        mutate(nowMs) { st ->
            st.copy(
                agents = st.agents.filterNot { it.id == agentId },
                tasks = st.tasks.filterNot { it.agentId == agentId && it.status in ACTIVE_TASK },
            )
        }
    }

    /** Sohbet penceresinden model ataması. */
    fun setModel(agentId: String, modelEntryId: String?, nowMs: Long = System.currentTimeMillis()): FleetAgent? =
        updateAgent(agentId, nowMs) { it.copy(modelEntryId = modelEntryId) }

    // ---------------------------------------------------------------- görev işlemleri

    fun enqueue(
        agentId: String,
        prompt: String,
        originSessionId: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): FleetTask? {
        var created: FleetTask? = null
        mutate(nowMs) { st ->
            if (st.agents.none { it.id == agentId }) return@mutate st
            val task = FleetTask(
                id = "task-" + UUID.randomUUID().toString().take(8),
                agentId = agentId,
                prompt = prompt,
                originSessionId = originSessionId,
                status = TaskStatus.QUEUED,
                createdAtMs = nowMs,
            )
            created = task
            val agents = st.agents.map { a ->
                if (a.id == agentId && a.status == AgentStatus.IDLE) a.copy(status = AgentStatus.QUEUED) else a
            }
            st.copy(agents = agents, tasks = st.tasks + task)
        }
        return created
    }

    /** Sıradaki çalıştırılabilir görevi alır: status RUNNING, attempts++. */
    fun claimNext(agentId: String, nowMs: Long = System.currentTimeMillis()): FleetTask? {
        var claimed: FleetTask? = null
        mutate(nowMs) { st ->
            val agent = st.agents.firstOrNull { it.id == agentId } ?: return@mutate st
            if (agent.status == AgentStatus.PAUSED) return@mutate st
            val next = st.tasks
                .filter { it.agentId == agentId && it.status == TaskStatus.QUEUED }
                .filter { it.nextRetryAtMs == null || it.nextRetryAtMs <= nowMs }
                .minByOrNull { it.createdAtMs } ?: return@mutate st
            val started = next.copy(
                status = TaskStatus.RUNNING,
                attempts = next.attempts + 1,
                startedAtMs = nowMs,
                nextRetryAtMs = null,
            )
            claimed = started
            st.copy(
                agents = st.agents.map { a ->
                    if (a.id == agentId) a.copy(status = AgentStatus.RUNNING, currentTaskId = started.id) else a
                },
                tasks = st.tasks.map { t -> if (t.id == started.id) started else t },
            )
        }
        return claimed
    }

    fun complete(
        taskId: String,
        summary: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): FleetEvent? {
        var ev: FleetEvent? = null
        mutate(nowMs) { st ->
            val task = st.tasks.firstOrNull { it.id == taskId } ?: return@mutate st
            val done = task.copy(
                status = TaskStatus.DONE,
                finishedAtMs = nowMs,
                resultSummary = summary,
                lastError = null,
                nextRetryAtMs = null,
            )
            val agent = st.agents.firstOrNull { it.id == task.agentId }
            if (agent != null && agent.guardian.notifyOnComplete) {
                ev = FleetEvent(
                    atMs = nowMs,
                    kind = EVENT_TASK_DONE,
                    agentId = task.agentId,
                    taskId = task.id,
                    message = "${agent.name}: görev tamamlandı — ${summary.orEmpty().take(140)}",
                )
            }
            val idle = if (agent != null) {
                agent.copy(
                    status = nextAgentStatus(st, agent, excludeTaskId = task.id),
                    currentTaskId = null,
                    lastError = null,
                )
            } else null
            st.copy(
                agents = st.agents.map { if (it.id == task.agentId) idle ?: it else it },
                tasks = st.tasks.map { t -> if (t.id == task.id) done else t },
            )
        }
        ev?.let { appendEvent(it) }
        return ev
    }

    /**
     * Görev hata ile kesildi: ajanın bekçi ayarına göre YENİDEN DENE / VAZGEÇ.
     * Durum ve checkpoint silinmez — kaldığı yerden devam eder.
     */
    fun fail(
        taskId: String,
        error: String,
        nowMs: Long = System.currentTimeMillis(),
    ): FleetGuardian.Decision? {
        var decision: FleetGuardian.Decision? = null
        var event: FleetEvent? = null
        mutate(nowMs) { st ->
            val task = st.tasks.firstOrNull { it.id == taskId } ?: return@mutate st
            val agent = st.agents.firstOrNull { it.id == task.agentId } ?: return@mutate st
            val d = FleetGuardian.onFailure(task, agent, nowMs, error)
            decision = d
            val next = when (d.verdict) {
                FleetGuardian.Verdict.RETRY -> {
                    val retry = task.copy(
                        status = TaskStatus.QUEUED,
                        nextRetryAtMs = d.nextRetryAtMs,
                        lastError = error,
                    )
                    st.copy(
                        agents = st.agents.map { a ->
                            if (a.id == agent.id) a.copy(status = AgentStatus.QUEUED, currentTaskId = null, lastError = error) else a
                        },
                        tasks = st.tasks.map { t -> if (t.id == task.id) retry else t },
                    )
                }
                FleetGuardian.Verdict.PAUSE -> {
                    val paused = task.copy(status = TaskStatus.WAITING_INPUT, lastError = error)
                    st.copy(
                        agents = st.agents.map { a ->
                            if (a.id == agent.id) a.copy(status = AgentStatus.PAUSED, lastError = error) else a
                        },
                        tasks = st.tasks.map { t -> if (t.id == task.id) paused else t },
                    )
                }
                FleetGuardian.Verdict.GIVE_UP -> {
                    val failed = task.copy(status = TaskStatus.FAILED, finishedAtMs = nowMs, lastError = error)
                    st.copy(
                        agents = st.agents.map { a ->
                            if (a.id == agent.id) a.copy(status = AgentStatus.ERROR, currentTaskId = null, lastError = error) else a
                        },
                        tasks = st.tasks.map { t -> if (t.id == task.id) failed else t },
                    )
                }
            }
            if (agent.guardian.notifyOnError) {
                event = FleetEvent(
                    atMs = nowMs,
                    kind = if (d.verdict == FleetGuardian.Verdict.RETRY) EVENT_TASK_RETRY else EVENT_TASK_FAILED,
                    agentId = agent.id,
                    taskId = task.id,
                    message = d.message,
                )
            }
            next
        }
        event?.let { appendEvent(it) }
        return decision
    }

    fun cancel(taskId: String, nowMs: Long = System.currentTimeMillis()) {
        mutate(nowMs) { st ->
            val task = st.tasks.firstOrNull { it.id == taskId } ?: return@mutate st
            st.copy(
                tasks = st.tasks.map { t ->
                    if (t.id == task.id) t.copy(status = TaskStatus.CANCELLED, finishedAtMs = nowMs) else t
                },
                agents = st.agents.map { a ->
                    if (a.id == task.agentId && a.currentTaskId == task.id) {
                        a.copy(status = nextAgentStatus(st, a, excludeTaskId = task.id), currentTaskId = null)
                    } else a
                },
            )
        }
    }

    /** Duraklatılmış/hatalı görevi kaldığı yerden devam ettirir (attempts korunur). */
    fun resume(taskId: String, nowMs: Long = System.currentTimeMillis()): FleetTask? {
        var out: FleetTask? = null
        mutate(nowMs) { st ->
            val task = st.tasks.firstOrNull { it.id == taskId } ?: return@mutate st
            if (task.status !in setOf(TaskStatus.WAITING_INPUT, TaskStatus.FAILED, TaskStatus.QUEUED)) return@mutate st
            val resumed = task.copy(status = TaskStatus.QUEUED, nextRetryAtMs = null)
            out = resumed
            st.copy(
                tasks = st.tasks.map { t -> if (t.id == task.id) resumed else t },
                agents = st.agents.map { a ->
                    if (a.id == task.agentId && a.status != AgentStatus.RUNNING) {
                        a.copy(status = AgentStatus.QUEUED)
                    } else a
                },
            )
        }
        return out
    }

    // ---------------------------------------------------------------- süreç ölümü kurtarma

    /**
     * [T-fleet-crash-recovery] Süreç, görev RUNNING iken öldüyse (OOM, sistem
     * kill, FGS timeout, çökme) görev diskte RUNNING kalır ve `claimNext` onu
     * bir daha almaz — görev sessizce askıda kalırdı. Yeni sürecin açılışında
     * bu çağrı yarım kalan RUNNING görevleri kaldığı yerden yeniden kuyruğa
     * alır (deneme sayısı korunur; bekçi yeniden deneme hakkını yönetir).
     *
     * @return yeniden kuyruğa alınan görev sayısı.
     */
    fun recoverInterrupted(nowMs: Long = System.currentTimeMillis()): Int {
        var recovered = 0
        mutate(nowMs) { st ->
            val running = st.tasks.filter { it.status == TaskStatus.RUNNING }
            if (running.isEmpty()) return@mutate st
            recovered = running.size
            val requeued = st.tasks.map { t ->
                if (t.status == TaskStatus.RUNNING) {
                    t.copy(
                        status = TaskStatus.QUEUED,
                        nextRetryAtMs = null,
                        lastError = "process restarted while running",
                    )
                } else t
            }
            val agents = st.agents.map { a ->
                if (a.status == AgentStatus.RUNNING) {
                    a.copy(status = AgentStatus.QUEUED, currentTaskId = null, lastError = "process restarted")
                } else a
            }
            st.copy(tasks = requeued, agents = agents)
        }
        return recovered
    }

    // ---------------------------------------------------------------- bekçi turu

    /**
     * Periyodik bekçi turu: süresi dolmuş çalışan görevleri kes (ve bekçi
     * kararıyla yeniden kuyruğa al) + zamanı gelmiş yeniden denemeleri
     * raporlar. Dönen olaylar kullanıcıya uyarı olarak iletilir.
     */
    fun tick(nowMs: Long = System.currentTimeMillis()): List<FleetEvent> {
        val events = ArrayList<FleetEvent>()
        val st0 = load()
        for (task in FleetGuardian.staleTasks(st0, nowMs)) {
            val agent = st0.agents.firstOrNull { it.id == task.agentId } ?: continue
            val d = FleetGuardian.onFailure(task, agent, nowMs, "stale: ${agent.guardian.maxRuntimeMinutes} dk aşıldı")
            mutate(nowMs) { st ->
                val t = st.tasks.firstOrNull { it.id == task.id } ?: return@mutate st
                val a = st.agents.firstOrNull { it.id == task.agentId } ?: return@mutate st
                val nt = if (d.verdict == FleetGuardian.Verdict.RETRY) {
                    t.copy(status = TaskStatus.QUEUED, nextRetryAtMs = d.nextRetryAtMs, lastError = "timeout")
                } else {
                    t.copy(status = TaskStatus.FAILED, finishedAtMs = nowMs, lastError = "timeout")
                }
                val na = if (d.verdict == FleetGuardian.Verdict.RETRY) {
                    a.copy(status = AgentStatus.QUEUED, currentTaskId = null, lastError = "timeout")
                } else {
                    a.copy(status = AgentStatus.ERROR, currentTaskId = null, lastError = "timeout")
                }
                st.copy(
                    tasks = st.tasks.map { x -> if (x.id == t.id) nt else x },
                    agents = st.agents.map { x -> if (x.id == a.id) na else x },
                )
            }
            if (agent.guardian.notifyOnError) {
                events += FleetEvent(
                    atMs = nowMs,
                    kind = if (d.verdict == FleetGuardian.Verdict.RETRY) EVENT_TASK_RETRY else EVENT_TASK_FAILED,
                    agentId = agent.id,
                    taskId = task.id,
                    message = d.message,
                )
            }
        }
        events.forEach { appendEvent(it) }
        return events
    }

    // ---------------------------------------------------------------- olaylar

    fun appendEvent(event: FleetEvent) = synchronized(lock) {
        runCatching {
            dir.mkdirs()
            val line = json.encodeToString(event) + "\n"
            val all = if (eventsFile.isFile) eventsFile.readLines().filter { it.isNotBlank() } else emptyList()
            val kept = (all + line).takeLast(MAX_EVENTS)
            val tmp = File(dir, "$FILE_EVENTS.tmp")
            tmp.writeText(kept.joinToString("\n") + "\n")
            if (!tmp.renameTo(eventsFile)) {
                eventsFile.writeText(tmp.readText())
                tmp.delete()
            }
        }
        Unit
    }

    fun events(limit: Int = 50): List<FleetEvent> {
        if (!eventsFile.isFile) return emptyList()
        val lines = runCatching { eventsFile.readLines() }.getOrDefault(emptyList())
        return lines.filter { it.isNotBlank() }
            .mapNotNull { runCatching { json.decodeFromString<FleetEvent>(it) }.getOrNull() }
            .takeLast(limit.coerceAtLeast(1))
            .reversed()
    }

    fun clearEvents() = synchronized(lock) { runCatching { eventsFile.delete() }; Unit }

    // ---------------------------------------------------------------- yardımcılar

    private fun nextAgentStatus(st: FleetState, agent: FleetAgent, excludeTaskId: String?): AgentStatus {
        val hasQueued = st.tasks.any {
            it.agentId == agent.id && it.id != excludeTaskId &&
                (it.status == TaskStatus.QUEUED || it.status == TaskStatus.RUNNING)
        }
        return if (hasQueued) AgentStatus.QUEUED else AgentStatus.IDLE
    }

    private val ACTIVE_TASK = setOf(TaskStatus.QUEUED, TaskStatus.RUNNING, TaskStatus.WAITING_INPUT)

    companion object {
        const val FILE_STATE = "fleet.json"
        const val FILE_EVENTS = "fleet-events.jsonl"
        const val MAX_EVENTS = 500

        const val EVENT_TASK_DONE = "task_done"
        const val EVENT_TASK_FAILED = "task_failed"
        const val EVENT_TASK_RETRY = "task_retry"

        /** `filesDir/minis-global/fleet` — guest'te `/var/minis/shared/fleet`. */
        fun defaultDir(filesDir: File): File = File(filesDir, "minis-global/fleet")
    }
}
