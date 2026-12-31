package com.openminis.app.screenuse.live

import java.util.concurrent.CopyOnWriteArrayList

/**
 * [T-canli-ekran-04-gorev] Canlı oturumun görev defteri (doğal dil görevleri).
 *
 * Kullanıcı "YouTube'a gir şu müziği aç" dediğinde `delegate_task` kuyruğa bir
 * görev yazar; bu defter o görevin durumunu, hangi ajan oturumunda koştuğunu
 * ve sonucunu tutar. "Ne yapıyordun?" / "geri geldim" sorularına [describe] ile
 * tek satır yanıt verir.
 *
 * Saf JVM: Android bağımlılığı yok, zaman dışarıdan geçilir (test dostu).
 */
object LiveTaskLedger {

    enum class Status { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

    data class Task(
        val id: String,
        val goal: String,
        val status: Status,
        val sessionId: String = "",
        val queuedAtMs: Long = 0L,
        val startedAtMs: Long = 0L,
        val endedAtMs: Long = 0L,
        val summary: String = "",
    ) {
        val finished: Boolean get() = status == Status.DONE || status == Status.FAILED || status == Status.CANCELLED
    }

    private const val HISTORY_MAX = 10
    private val tasks = CopyOnWriteArrayList<Task>()
    @Volatile private var seq = 0L

    fun enqueue(goal: String, nowMs: Long): Task {
        val t = Task(id = "t${++seq}", goal = goal.take(500), status = Status.QUEUED, queuedAtMs = nowMs)
        tasks.add(t)
        trim()
        return t
    }

    fun begin(id: String, sessionId: String, nowMs: Long): Task? = update(id) {
        it.copy(status = Status.RUNNING, sessionId = sessionId, startedAtMs = nowMs)
    }

    fun finish(id: String, ok: Boolean, summary: String, nowMs: Long): Task? = update(id) {
        it.copy(
            status = if (ok) Status.DONE else Status.FAILED,
            endedAtMs = nowMs,
            summary = summary.take(300),
        )
    }

    fun cancelRunning(nowMs: Long): Int {
        var n = 0
        for (t in tasks) {
            if (t.status == Status.QUEUED || t.status == Status.RUNNING) {
                update(t.id) { it.copy(status = Status.CANCELLED, endedAtMs = nowMs, summary = "kullanıcı durdurdu") }
                n++
            }
        }
        return n
    }

    /** Hâlâ çalışan ya da kuyrukta bekleyen görev (en yenisi). */
    fun current(): Task? = tasks.lastOrNull { t -> t.status == Status.QUEUED || t.status == Status.RUNNING }

    fun running(): Task? = tasks.lastOrNull { it.status == Status.RUNNING }

    fun all(): List<Task> = tasks.toList()

    fun last(): Task? = tasks.lastOrNull()

    /** "Ne yapıyordun?" / "geri gel" için tek satır özet. */
    fun describe(): String {
        val cur = current()
        if (cur != null) {
            return when (cur.status) {
                Status.QUEUED -> "sırada: ${cur.goal.take(80)}"
                Status.RUNNING -> "şu anda yapıyorum: ${cur.goal.take(80)}"
                else -> "boşta"
            }
        }
        val last = last() ?: return "henüz görev yok"
        return when (last.status) {
            Status.DONE -> "bitti: ${last.goal.take(60)} → ${last.summary.take(80)}"
            Status.FAILED -> "başarısız: ${last.goal.take(60)} → ${last.summary.take(80)}"
            Status.CANCELLED -> "durduruldu: ${last.goal.take(60)}"
            else -> "boşta"
        }
    }

    private fun update(id: String, f: (Task) -> Task): Task? {
        val i = tasks.indexOfFirst { it.id == id }
        if (i < 0) return null
        val next = f(tasks[i])
        tasks[i] = next
        return next
    }

    private fun trim() {
        while (tasks.size > HISTORY_MAX) {
            val idx = tasks.indexOfFirst { it.finished }
            if (idx < 0) break
            tasks.removeAt(idx)
        }
    }

    fun resetForTest() {
        tasks.clear()
        seq = 0L
    }
}
