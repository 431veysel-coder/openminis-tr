package com.openminis.app.ciseat

/**
 * [T-ci-event-loop] CI otomatik düzeltme döngüsü — **olaya dayalı**.
 *
 * Zamanlayıcı YOK: tetikleyici her zaman bir *olay* (gözlenen durum geçişi ya
 * da ajan yaşam döngüsü). [CiEventLoop.reduce] saftır: verilen olaya karşı
 * yeni dal durumunu ve yapılacak eylem listesini döndürür.
 *
 * Dal başına bağımsız durum vardır (`Map<branch, BranchLoop>`) — birden çok
 * dalda iş olabilir; biri diğerini etkilemez.
 */
sealed class CiSignal {
    /** Bir gözlemci (panel yenileme, push, araç, watch) koşu sonucunu gördü. */
    data class RunObserved(
        val branch: String,
        val runId: Long,
        val sha: String = "",
        val ok: Boolean,
        val atMs: Long = 0L,
    ) : CiSignal()

    /** Ajan yarıda kaldı (süreç öldü, iş iptal oldu, yeniden başlatma). */
    data class AgentInterrupted(
        val branch: String,
        val runId: Long,
        val reason: String = "",
        val atMs: Long = 0L,
    ) : CiSignal()

    /** Ajan düzeltmeyi denedi ve hata aldı. */
    data class AgentFailed(
        val branch: String,
        val runId: Long,
        val error: String = "",
        val atMs: Long = 0L,
    ) : CiSignal()

    /** Ajan düzeltme turunu bitirdi: yeni koşunun gelmesini bekle. */
    data class AgentDone(
        val branch: String,
        val runId: Long,
        val atMs: Long = 0L,
    ) : CiSignal()
}

enum class LoopPhase { IDLE, FIXING, WAITING, DONE, GAVE_UP }

data class BranchLoop(
    val branch: String,
    val runId: Long = 0L,
    val sha: String = "",
    val phase: LoopPhase = LoopPhase.IDLE,
    val attempts: Int = 0,
    val maxAttempts: Int = 3,
    val lastOk: Boolean? = null,
    val lastReason: String = "",
)

sealed class CiAction {
    data class DispatchFix(val branch: String, val runId: Long, val attempt: Int) : CiAction()
    data class RetryAfterInterrupt(val branch: String, val runId: Long, val attempt: Int) : CiAction()
    data class Close(val branch: String, val runId: Long) : CiAction()
    data class GiveUp(val branch: String, val runId: Long, val reason: String) : CiAction()
}

object CiEventLoop {

    /** Yeni dal durumu (ilk olay) için varsayılan: boş. */
    private fun loopOf(state: Map<String, BranchLoop>, branch: String): BranchLoop =
        state[branch] ?: BranchLoop(branch = branch)

    fun reduce(
        state: Map<String, BranchLoop>,
        signal: CiSignal,
        defaultMaxAttempts: Int = 3,
    ): Pair<Map<String, BranchLoop>, List<CiAction>> {
        val branch = when (signal) {
            is CiSignal.RunObserved -> signal.branch
            is CiSignal.AgentInterrupted -> signal.branch
            is CiSignal.AgentFailed -> signal.branch
            is CiSignal.AgentDone -> signal.branch
        }
        val cur = loopOf(state, branch).let {
            if (it.maxAttempts == 3 && defaultMaxAttempts != 3) it.copy(maxAttempts = defaultMaxAttempts) else it
        }
        val actions = ArrayList<CiAction>()
        var next: BranchLoop = cur

        when (signal) {
            is CiSignal.RunObserved -> {
                when {
                    signal.ok -> {
                        // Yeşil: döngüyü kapat; hiç açık iş yoksa eylem yok.
                        if (cur.phase == LoopPhase.FIXING || cur.phase == LoopPhase.WAITING || cur.attempts > 0) {
                            actions += CiAction.Close(branch, signal.runId)
                        }
                        next = cur.copy(
                            runId = signal.runId, sha = signal.sha.ifBlank { cur.sha },
                            phase = LoopPhase.DONE, attempts = 0, lastOk = true, lastReason = "",
                        )
                    }
                    else -> {
                        // Aynı koşu için ikinci kırmızı gözlem: kopya iş YOK (dedupe).
                        val sameRunActive = cur.runId == signal.runId &&
                            (cur.phase == LoopPhase.FIXING || cur.phase == LoopPhase.WAITING)
                        if (!sameRunActive) {
                            val attempts = cur.attempts + 1
                            if (attempts > cur.maxAttempts.coerceAtLeast(1)) {
                                actions += CiAction.GiveUp(branch, signal.runId, "deneme sınırı aşıldı")
                                next = cur.copy(runId = signal.runId, sha = signal.sha.ifBlank { cur.sha },
                                    phase = LoopPhase.GAVE_UP, attempts = attempts, lastOk = false,
                                    lastReason = "deneme sınırı aşıldı")
                            } else {
                                actions += CiAction.DispatchFix(branch, signal.runId, attempts)
                                next = cur.copy(runId = signal.runId, sha = signal.sha.ifBlank { cur.sha },
                                    phase = LoopPhase.FIXING, attempts = attempts, lastOk = false)
                            }
                        }
                    }
                }
            }

            is CiSignal.AgentInterrupted, is CiSignal.AgentFailed -> {
                val reason = when (signal) {
                    is CiSignal.AgentInterrupted -> signal.reason.ifBlank { "kesildi" }
                    is CiSignal.AgentFailed -> signal.error.ifBlank { "ajan hatası" }
                    else -> ""
                }
                val runId = when (signal) {
                    is CiSignal.AgentInterrupted -> signal.runId
                    is CiSignal.AgentFailed -> signal.runId
                    else -> 0L
                }
                if (cur.phase == LoopPhase.FIXING || cur.phase == LoopPhase.WAITING) {
                    val attempts = cur.attempts + 1
                    if (attempts > cur.maxAttempts.coerceAtLeast(1)) {
                        actions += CiAction.GiveUp(branch, runId.let { if (it == 0L) cur.runId else it }, reason)
                        next = cur.copy(phase = LoopPhase.GAVE_UP, attempts = attempts, lastReason = reason)
                    } else {
                        actions += CiAction.RetryAfterInterrupt(branch, runId.let { if (it == 0L) cur.runId else it }, attempts)
                        next = cur.copy(phase = LoopPhase.FIXING, attempts = attempts, lastReason = reason)
                    }
                }
            }

            is CiSignal.AgentDone -> {
                if (cur.phase == LoopPhase.FIXING) {
                    next = cur.copy(phase = LoopPhase.WAITING)
                }
            }
        }

        val out = LinkedHashMap(state)
        out[branch] = next
        return out to actions
    }

    /** Açık (iş süren) dallar: panel "düzeltiliyor" şeridi bunları gösterir. */
    fun activeBranches(state: Map<String, BranchLoop>): List<BranchLoop> =
        state.values.filter { it.phase == LoopPhase.FIXING || it.phase == LoopPhase.WAITING }
}
