package com.openminis.app.ciseat

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.ThinkingLevel
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.data.repository.requestCredential
import com.openminis.app.logging.AppLogger
import com.openminis.app.provider.ProviderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * [T-build-seat] Git panelinin derleme gozlemcisi — sohbetten BAGIMSIZ.
 *
 * Amac: derleme (GitHub Actions) isi ayri bir "seatte" dursun. Bu nesne kendi
 * coroutine'inde workflow kosularini yoklar, bitince bildirir ve (istenirse)
 * secili modelle basarisiz job'un logundan kisa bir yorum uretir. Sohbetin
 * modeli ve akisi bu donguden etkilenmez: kullanici derleme calisirken
 * sohbete devam edebilir.
 *
 * Model secimi [BuildSeatStore.config] -> `modelEntryUuid`; bos ise ilk etkin
 * model kullanilir (GitCommitMessageGenerator ile ayni cozumleme).
 */
object BuildSeat {

    private const val TAG = "BuildSeat"
    private const val POLL_ACTIVE_MS = 8_000L
    private const val POLL_IDLE_MS = 20_000L
    private const val CHANNEL_ID = "minis_build_seat"
    private const val SUMMARY_TIMEOUT_MS = 60_000L
    private const val SUMMARY_MAX_TOKENS = 500

    data class State(
        val watching: Boolean = false,
        val owner: String = "",
        val repo: String = "",
        val branch: String = "",
        val runs: List<CiActionsClient.Run> = emptyList(),
        val loading: Boolean = false,
        val error: String? = null,
        val tokenMissing: Boolean = false,
        val detailRunId: Long? = null,
        val detailJobs: List<CiActionsClient.Job> = emptyList(),
        val detailLoading: Boolean = false,
        val detailError: String? = null,
        val summaryRunId: Long? = null,
        val summary: String = "",
        val summarizing: Boolean = false,
        val lastFinishedRunId: Long? = null,
        val lastFinishedOk: Boolean? = null,
        val lastFinishedName: String = "",
        val lastPollAtMs: Long = 0L,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var watchJob: Job? = null
    private var scope: CoroutineScope? = null
    private val seenStatus = java.util.concurrent.ConcurrentHashMap<Long, String>()

    private fun appScope(context: Context): CoroutineScope {
        val app = context.applicationContext as? MinisApp
        return app?.appCoroutineScopes?.io ?: CoroutineScope(Dispatchers.IO).also { scope = it }
    }

    private fun token(context: Context): String? {
        val app = context.applicationContext as? MinisApp ?: return null
        return runCatching { app.envVarRepository.getActiveValue("GITHUB_TOKEN") }.getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    /** Izlemeyi baslatir; ayni repo/dal icin ikinci cagri var olan isi yeniden kullanir. */
    fun watch(context: Context, owner: String, repo: String, branch: String) {
        val current = _state.value
        if (current.watching && current.owner == owner && current.repo == repo && current.branch == branch) return
        watchJob?.cancel()
        val app = context.applicationContext
        val sc = appScope(app)
        _state.update {
            it.copy(watching = true, owner = owner, repo = repo, branch = branch, error = null,
                detailRunId = null, detailJobs = emptyList())
        }
        watchJob = sc.launch {
            while (true) {
                poll(app)
                val active = _state.value.runs.any { it.active }
                delay(if (active) POLL_ACTIVE_MS else POLL_IDLE_MS)
            }
        }
    }

    fun stop() {
        watchJob?.cancel()
        watchJob = null
        _state.update { it.copy(watching = false) }
    }

    fun refresh(context: Context) {
        val s = _state.value
        if (!s.watching) return
        val app = context.applicationContext
        appScope(app).launch { poll(app) }
    }

    private suspend fun poll(context: Context) {
        val s = _state.value
        if (s.owner.isBlank() || s.repo.isBlank()) return
        val tok = token(context)
        if (tok == null) {
            _state.update { it.copy(tokenMissing = true, loading = false) }
            return
        }
        withContext(Dispatchers.IO) {
            runCatching {
                CiActionsClient(tok).runs(s.owner, s.repo, s.branch.ifBlank { null })
            }.onSuccess { runs ->
                val finished = runs.firstOrNull { r ->
                    !r.active && seenStatus[r.id]?.let { st -> st != "completed" } == true
                } ?: runs.firstOrNull { r ->
                    !r.active && seenStatus[r.id] == null && System.currentTimeMillis() - r.updatedAtMs < 120_000
                }
                runs.forEach { seenStatus[it.id] = it.status }
                _state.update {
                    it.copy(runs = runs, loading = false, error = null, tokenMissing = false,
                        lastPollAtMs = System.currentTimeMillis())
                }
                if (finished != null) {
                    onRunFinished(context, finished)
                }
            }.onFailure { t ->
                _state.update { it.copy(loading = false, error = t.message ?: t::class.java.simpleName) }
            }
        }
    }

    private fun onRunFinished(context: Context, run: CiActionsClient.Run) {
        val ok = run.ok
        _state.update {
            it.copy(lastFinishedRunId = run.id, lastFinishedOk = ok, lastFinishedName = run.name)
        }
        notifyFinished(context, run, ok)
        AppLogger.info(TAG, "run ${run.id} finished ok=$ok")
        // [T-git-task-desk] Kirmizi kosu: acik git gorevini duzeltme turuna al.
        // [T-ci-event-loop] Olaya dayali dongu: kirmizi -> dal bazli duzeltme isi,
        // yesil -> donguyu kapat. Ayni kosu icin ikinci gozlem is URETMEZ (dedupe).
        val branch = run.branch.ifBlank { _state.value.branch }
        runCatching {
            CiLoopStore.onRunObserved(
                context,
                branch = branch,
                runId = run.id,
                sha = run.headSha,
                ok = ok,
                logTail = if (ok) "" else "run ${run.id} ${run.name} basarisiz (${branch})",
            )
        }
        // [T-auto-update-rule] Yesil kosu (main): kural geregi guncellemeyi indir + kur.
        if (ok) runCatching { AutoUpdateRule.onBuildFinished(context, run.id, true) }
    }

    private fun notifyFinished(context: Context, run: CiActionsClient.Run, ok: Boolean) {
        runCatching {
            val nm = NotificationManagerCompat.from(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !nm.areNotificationsEnabled()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val mgr = context.getSystemService(NotificationManager::class.java)
                if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                    mgr.createNotificationChannel(
                        NotificationChannel(
                            CHANNEL_ID,
                            context.getString(R.string.build_notif_channel),
                            NotificationManager.IMPORTANCE_DEFAULT,
                        ),
                    )
                }
            }
            val title = context.getString(
                if (ok) R.string.build_notif_done_ok else R.string.build_notif_done_fail,
                run.name,
            )
            val body = buildString {
                append(run.branch.ifBlank { "-" })
                append(" · ")
                append(run.conclusion ?: run.status)
                if (run.headSha.length >= 7) append(" · ").append(run.headSha.take(7))
            }
            val n = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_status)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            nm.notify(CHANNEL_ID.hashCode() + (run.id % 1000).toInt(), n)
        }.onFailure { AppLogger.warning(TAG, "notify failed: ${it.message}") }
    }

    /** Detay gorunumunu kapatir (listeye donus). */
    fun closeDetail() {
        _state.update { it.copy(detailRunId = null, detailJobs = emptyList(), detailLoading = false, detailError = null) }
    }

    /** Bir kosunun job'larini yukler (detay paneli). */
    fun loadJobs(context: Context, runId: Long) {
        val s = _state.value
        val tok = token(context) ?: run {
            _state.update { it.copy(tokenMissing = true) }
            return
        }
        _state.update { it.copy(detailRunId = runId, detailLoading = true, detailError = null, detailJobs = emptyList()) }
        appScope(context).launch {
            withContext(Dispatchers.IO) {
                runCatching { CiActionsClient(tok).jobs(s.owner, s.repo, runId) }
                    .onSuccess { jobs ->
                        _state.update { it.copy(detailJobs = jobs, detailLoading = false) }
                    }
                    .onFailure { t ->
                        _state.update { it.copy(detailLoading = false, detailError = t.message) }
                    }
            }
        }
    }

    /**
     * Secili modelle basarisiz job'larin log kuyrugundan kisa bir teshis ister.
     * Sonuc [State.summary]'de tutulur; sohbet oturumuna dokunmaz.
     */
    fun explainFailure(context: Context, providerRepository: ProviderRepository, runId: Long) {
        val s = _state.value
        val tok = token(context)
        if (tok == null) {
            _state.update { it.copy(tokenMissing = true) }
            return
        }
        _state.update { it.copy(summaryRunId = runId, summarizing = true, summary = "") }
        appScope(context).launch {
            val text = runCatching {
                val client = CiActionsClient(tok)
                val jobs = if (s.detailRunId == runId && s.detailJobs.isNotEmpty()) s.detailJobs else client.jobs(s.owner, s.repo, runId)
                val failed = jobs.filter { it.failed }.ifEmpty { jobs.filter { it.conclusion != "success" } }
                val logs = withContext(Dispatchers.IO) {
                    failed.take(2).map { j ->
                        val tail = runCatching { client.logTail(s.owner, s.repo, j.id, 5000) }.getOrDefault("")
                        "### job: ${j.name}\n$tail"
                    }.joinToString("\n\n")
                }
                val prompt = buildPrompt(
                    workflow = s.runs.firstOrNull { it.id == runId }?.name ?: "workflow",
                    branch = s.branch,
                    failed = failed.map { it.name },
                    logs = logs,
                )
                askModel(context, providerRepository, prompt)
            }.getOrElse { t ->
                AppLogger.warning(TAG, "explain failed: ${t.message}")
                "ERROR: ${t.message}"
            }
            _state.update { it.copy(summarizing = false, summary = text) }
        }
    }

    internal fun buildPrompt(workflow: String, branch: String, failed: List<String>, logs: String): String =
        "Workflow: $workflow\nBranch: $branch\nFailed jobs: ${failed.joinToString(", ").ifBlank { "-" }}\n\n" +
            "Log tail:\n${logs.takeLast(7000)}\n\n" +
            "GitHub Actions derlemesi basarisiz. Kisa ve uygulanabilir yaz: (1) kok neden, (2) duzeltme adimlari, " +
            "(3) degisecek dosya/satir varsa belirt. En fazla 200 kelime, Turkce."

    private suspend fun askModel(context: Context, providerRepository: ProviderRepository, prompt: String): String {
        val cfg = providerRepository.config.value
        val enabled = cfg.instances.filter { it.isEnabled }.associateBy { it.id }
        val wanted = BuildSeatStore.config.value.modelEntryUuid
        val entry = (wanted?.let { id -> cfg.modelEntries.firstOrNull { it.uuid == id } }
            ?: cfg.modelEntries.firstOrNull { e -> !e.isHidden && enabled.containsKey(e.providerInstanceId) })
            ?: return context.getString(R.string.build_summary_no_model)
        val instance = enabled[entry.providerInstanceId] ?: return context.getString(R.string.build_summary_no_model)
        val key = providerRepository.requestCredential(instance)?.first ?: return context.getString(R.string.build_summary_no_model)
        val provider = runCatching { ProviderFactory.create(instance, key, entry.baseModel, context) }.getOrNull()
            ?: return context.getString(R.string.build_summary_no_model)
        return try {
            val resp = withTimeout(SUMMARY_TIMEOUT_MS) {
                provider.sendMessage(
                    messages = listOf(LLMMessage(role = LLMMessage.Role.USER, content = prompt)),
                    systemPrompt = "Sen bir CI derleme uzmanisin. Yalnizca verilen loga dayan; uydurma.",
                    maxTokens = SUMMARY_MAX_TOKENS,
                    temperature = entry.overrides.temperature ?: 0.2,
                    thinkingLevel = ThinkingLevel.OFF,
                )
            }
            resp.text.trim()
        } catch (t: Throwable) {
            AppLogger.warning(TAG, "model call failed: ${t.message}")
            "ERROR: ${t.message}"
        }
    }

    /** Yalniz testler icin. */
    internal fun resetForTest() {
        watchJob?.cancel()
        watchJob = null
        seenStatus.clear()
        _state.value = State()
    }
}
