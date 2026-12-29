package com.openminis.app.ciseat

import android.content.Context
import com.openminis.app.logging.AppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-ci-event-loop] Olaya dayalı CI düzeltme döngüsünün kalıcı durumu.
 *
 * **Zamanlayıcı yok.** Tetikleyiciler:
 *  - `BuildSeat` bir koşu bittiğini görür → [onRunObserved]
 *  - Git paneli yenilenir / dal değişir → [onPanelRefreshed] (durum tazeler, eylem üretmez)
 *  - Ajan kesilmiş görünürse → [onAgentInterrupted]
 *  - Ajan düzeltmeyi bitirdiğinde → [onAgentDone]
 *
 * Birden çok dal vardır; her dal kendi [BranchLoop] durumunu taşır ve
 * birbirini etkilemez. Durum prefs'te saklanır (uygulama ölüp açılınca
 * kaldığı yerden devam eder).
 */
object CiLoopStore {
    private const val PREFS = "minis_ci_loop"
    private const val KEY = "loops_json"
    private const val TAG = "CiLoopStore"

    private val _loops = MutableStateFlow<Map<String, BranchLoop>>(emptyMap())
    val loops: StateFlow<Map<String, BranchLoop>> = _loops.asStateFlow()

    @Volatile private var loaded = false

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val raw = prefs(ctx).getString(KEY, "") ?: ""
            _loops.value = decode(raw)
            loaded = true
        }
    }

    private fun persist(ctx: Context) {
        prefs(ctx).edit().putString(KEY, encode(_loops.value)).apply()
    }

    /**
     * [T-ci-webhook] GitHub `workflow_run` webhook gövdesi → döngü olayı.
     * Tetikleyici zamanlayıcı değil, dış olay (POST). İlgisiz gövdede boş liste.
     */
    fun onWebhookPayload(ctx: Context, body: String?): List<CiAction> {
        val sig = GitHubWebhookParser.toSignal(body, System.currentTimeMillis()) ?: return emptyList()
        return onRunObserved(ctx, sig.branch, sig.runId, sig.sha, sig.ok)
    }

    /** Koşu gözlendi (yeşil/kırmızı). Kırmızıysa döngü düzeltme işi başlatır. */
    fun onRunObserved(
        ctx: Context,
        branch: String,
        runId: Long,
        sha: String,
        ok: Boolean,
        logTail: String = "",
    ): List<CiAction> {
        ensureLoaded(ctx)
        val (next, actions) = CiEventLoop.reduce(
            _loops.value,
            CiSignal.RunObserved(branch = branch, runId = runId, sha = sha, ok = ok),
        )
        _loops.value = next
        persist(ctx)
        apply(ctx, actions, logTail)
        return actions
    }

    /** Ajan kesildi (süreç ölümü, iptal, yeniden başlatma): döngü yeniden dener. */
    fun onAgentInterrupted(ctx: Context, branch: String, runId: Long = 0L, reason: String = ""): List<CiAction> {
        ensureLoaded(ctx)
        val (next, actions) = CiEventLoop.reduce(
            _loops.value,
            CiSignal.AgentInterrupted(branch = branch, runId = runId, reason = reason),
        )
        _loops.value = next
        persist(ctx)
        apply(ctx, actions, "")
        return actions
    }

    /** Ajan düzeltme turunu bitirdi: yeni koşu gözlemine kadar bekle. */
    fun onAgentDone(ctx: Context, branch: String, runId: Long = 0L) {
        ensureLoaded(ctx)
        val (next, _) = CiEventLoop.reduce(_loops.value, CiSignal.AgentDone(branch = branch, runId = runId))
        _loops.value = next
        persist(ctx)
    }

    /**
     * [T-ci-event-loop] Panel tazelemesi gibi "durum sor" noktaları için:
     * yalnız açık dalları döndürür, eylem üretmez (saf okuma).
     */
    fun activeLoops(ctx: Context): List<BranchLoop> {
        ensureLoaded(ctx)
        return CiEventLoop.activeBranches(_loops.value)
    }

    private fun apply(ctx: Context, actions: List<CiAction>, logTail: String) {
        for (a in actions) {
            when (a) {
                is CiAction.DispatchFix -> {
                    AppLogger.info(TAG, "DispatchFix ${a.branch} #${a.runId} deneme=${a.attempt}")
                    runCatching { GitTaskDesk.feedCiFailure(ctx, a.branch, a.runId, logTail.ifBlank { "CI kirmizi: run ${a.runId}" }) }
                }
                is CiAction.RetryAfterInterrupt -> {
                    AppLogger.info(TAG, "RetryAfterInterrupt ${a.branch} deneme=${a.attempt}")
                    runCatching { GitTaskDesk.rekickBranch(ctx, a.branch) }
                }
                is CiAction.Close -> {
                    AppLogger.info(TAG, "Close ${a.branch} #${a.runId}")
                }
                is CiAction.GiveUp -> {
                    AppLogger.warning(TAG, "GiveUp ${a.branch} #${a.runId}: ${a.reason}")
                }
            }
        }
    }

    internal fun encode(state: Map<String, BranchLoop>): String {
        val arr = JSONArray()
        state.values.forEach { l ->
            arr.put(
                JSONObject()
                    .put("branch", l.branch).put("runId", l.runId).put("sha", l.sha)
                    .put("phase", l.phase.name).put("attempts", l.attempts)
                    .put("maxAttempts", l.maxAttempts).put("lastOk", l.lastOk ?: JSONObject.NULL)
                    .put("lastReason", l.lastReason),
            )
        }
        return arr.toString()
    }

    internal fun decode(raw: String): Map<String, BranchLoop> {
        if (raw.isBlank()) return emptyMap()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, BranchLoop>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val branch = o.optString("branch").takeIf { it.isNotBlank() } ?: continue
            out[branch] = BranchLoop(
                branch = branch,
                runId = o.optLong("runId"),
                sha = o.optString("sha"),
                phase = runCatching { LoopPhase.valueOf(o.optString("phase")) }.getOrDefault(LoopPhase.IDLE),
                attempts = o.optInt("attempts"),
                maxAttempts = o.optInt("maxAttempts", 3),
                lastOk = if (o.isNull("lastOk")) null else o.optBoolean("lastOk"),
                lastReason = o.optString("lastReason"),
            )
        }
        return out
    }

    internal fun resetForTest() {
        _loops.value = emptyMap()
        loaded = false
    }
}
